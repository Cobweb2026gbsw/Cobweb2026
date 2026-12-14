package com.drewdrew0414;

import com.drewdrew0414.domain.problem.*;
import com.drewdrew0414.domain.community.CommunityService;
import com.drewdrew0414.domain.community.CommunityRequests;
import com.drewdrew0414.domain.submission.*;
import com.drewdrew0414.domain.user.entity.User;
import com.drewdrew0414.global.security.CustomUserDetails;
import com.drewdrew0414.global.security.jwt.JwtTokenProvider;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 실제 PostgreSQL과 HTTP 서버에서 마이그레이션, 권한, 검수, 큐, 집계를 함께 검증합니다.
 * 사용자마다 고유 아이디를 사용하므로 테스트를 재실행해도 기존 테스트 기록과 충돌하지 않습니다.
 */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class MvpIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired ProblemService problems;
    @Autowired SubmissionService submissions;
    @Autowired JwtTokenProvider jwt;
    @Autowired DockerJudge dockerJudge;
    @Autowired ObjectMapper json;
    @Autowired com.drewdrew0414.domain.user.service.AuthService auth;
    @Autowired com.drewdrew0414.domain.user.service.PasswordResetService passwordReset;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired com.drewdrew0414.domain.user.service.EmailVerificationService emailVerification;
    @Autowired com.drewdrew0414.domain.user.service.AuthRateLimitService authRateLimit;
    @Autowired com.drewdrew0414.global.security.EmailCodeHash emailCodeHash;
    @org.springframework.beans.factory.annotation.Value("${local.server.port}") int port;
    private CustomUserDetails author,other,admin;
    @BeforeEach void setup(){
        author=user("USER");other=user("USER");admin=user("OPERATOR");
    }
    CustomUserDetails user(String role){
        String name="u"+UUID.randomUUID().toString().replace("-","").substring(0,12);
        db.update("INSERT INTO users(username,password,role) VALUES(?,'unused',?)",name,role);
        long id=db.queryForObject("SELECT id FROM users WHERE username=?",Long.class,name);
        User u=User.builder().username(name).password("unused").build();
        ReflectionTestUtils.setField(u,"id",id);
        ReflectionTestUtils.setField(u,"role",com.drewdrew0414.domain.user.entity.Role.valueOf(role));
        return new CustomUserDetails(u);
    }
    @Test void rankingSearchReturnsTheGlobalPositionAcrossPages() throws Exception {
        String name = author.getUsername();
        String prefix = UUID.randomUUID().toString().substring(0,8);
        db.update("""
            INSERT INTO users(username,password,rank_points)
            SELECT ? || n,'unused',100 FROM generate_series(1,30) n
            """, prefix);
        var response = get("/api/ranking?q=" + name.toUpperCase(java.util.Locale.ROOT), null);
        assertEquals(200,response.statusCode());
        var rows = json.readTree(response.body()).path("data");
        assertEquals(1,rows.size());
        assertEquals(name,rows.get(0).path("username").asText());
        long position = rows.get(0).path("position").asLong();
        assertTrue(position > 30);
        var page = get("/api/ranking?page=" + (position - 1) / 30, null);
        assertEquals(name,json.readTree(page.body()).path("data").get((int)((position-1)%30)).path("username").asText());
    }

    @Test void nextQuestionHonorsChapterOrderPageBoundariesAndFilters() throws Exception {
        String topic="unit-"+UUID.randomUUID();
        db.update("INSERT INTO tags(name) VALUES(?)",topic);
        db.update("INSERT INTO tags(name) VALUES('Lv.99-123') ON CONFLICT DO NOTHING");
        var numbers=new ArrayList<Integer>();
        for(int i=0;i<32;i++) {
            int number=problems.create(draft(),author);
            numbers.add(number);
            db.update("UPDATE problems SET status='PUBLISHED',visibility='PUBLIC',submission_count=? WHERE problem_number=?",i==31?3:0,number);
            db.update("""
                INSERT INTO problem_tags(problem_id,tag_id)
                SELECT p.id,t.id FROM problems p,tags t WHERE p.problem_number=? AND t.name=?
                """,number,topic);
            if(i==0 || i==2)db.update("""
                INSERT INTO problem_tags(problem_id,tag_id)
                SELECT p.id,t.id FROM problems p,tags t WHERE p.problem_number=? AND t.name='Lv.99-123'
                """,number);
        }
        assertEquals(0,problems.listPage(0,topic.replaceFirst("-", "_"),null,"all",null).totalItems());
        assertEquals(0,problems.listPage(0,topic.replaceFirst("-", "%"),null,"all",null).totalItems());
        assertTrue(problems.listPage(0,numbers.getFirst().toString(),null,"all",null).items().stream()
            .anyMatch(row -> numbers.getFirst().equals(row.get("problem_number"))));
        var listed=get("/api/problems?pagination=true&search="+topic,null);
        assertEquals(32,json.readTree(listed.body()).path("data").path("totalItems").asInt());
        var response=get("/api/problems/next?number="+numbers.get(29)+"&search="+topic,null);
        assertEquals(200,response.statusCode());assertEquals(numbers.get(30).intValue(),json.readTree(response.body()).path("data").path("number").asInt());
        assertEquals(new ProblemService.Neighbor(numbers.get(30),1),
            problems.nextPublic(numbers.get(29),false,topic,null,"all","number",null));
        assertEquals(new ProblemService.Neighbor(numbers.get(0),0),
            problems.nextPublic(numbers.get(31),false,topic,null,"all","submits",null));
        assertEquals(numbers.get(2).intValue(),problems.nextPublic(numbers.get(0),true,"",null,"all","number",null).number());
        assertNull(problems.nextPublic(numbers.get(31),false,topic,null,"all","number",null));
    }
    @Autowired CommunityService community;

    @Test void questionListAndCountFollowPublicLinkWithoutSearchingTitle() throws Exception {
        int number=problems.create(draft(),author);
        problems.requestReview(number,author);
        problems.review(number,new ProblemRequests.Review("PUBLISHED","검증"),admin);
        var question=new CommunityRequests.PostWrite("어떤 경우가 있을까요","조건 문의","PROBLEM_QNA",number);
        long id=community.createPost(question,author);
        community.createPost(new CommunityRequests.PostWrite("일반 글","본문","GENERAL",number),author);
        assertEquals(1L,problems.detail(number,null).get("questionCount"));
        var response=get("/api/community/posts?category=PROBLEM_QNA&problemNumber="+number,null);
        assertEquals(200,response.statusCode());assertEquals(1,json.readTree(response.body()).path("data").path("total").asInt());
        var listing=community.posts(0,"","PROBLEM_QNA",false,null,number);
        assertEquals(1L,listing.get("total"));
        assertEquals(1L,community.posts(0,"#"+number,"PROBLEM_QNA",false,null).get("total"));
        db.update("UPDATE problems SET visibility='PRIVATE' WHERE problem_number=?",number);
        assertEquals(0L,community.posts(0,"","PROBLEM_QNA",false,null,number).get("total"));
        db.update("UPDATE problems SET visibility='PUBLIC' WHERE problem_number=?",number);
        community.deletePost(id,1,author);
        assertEquals(0L,problems.detail(number,null).get("questionCount"));
        assertEquals(0L,community.posts(0,"","PROBLEM_QNA",false,null,number).get("total"));
    }
    @Autowired SubmissionHistory history;

    @Test void personalHistoryFindsOldestOf51AndScopesSearchPagesAndExport() throws Exception {
        int old=problems.create(draft(),author), later=problems.create(draft(),author);
        String code="def sol():\n    return '원문 <태그>'\n";
        for (int i=0;i<51;i++) {
            db.update("""
                INSERT INTO submissions(user_id,problem_id,language,status,source_code)
                SELECT ?,id,'PYTHON',?,? FROM problems WHERE problem_number=?
                """,author.getUserId(),i==0?"WRONG_ANSWER":"ACCEPTED",code,i==0?old:later);
        }
        var first=history.page(author,"","","",0);
        var response=get("/api/submissions/history?q="+old+"&result=WRONG_ANSWER&language=PYTHON",author);
        assertEquals(200,response.statusCode());assertEquals(1,json.readTree(response.body()).path("data").path("matches").asInt());
        assertEquals(51,first.total());assertEquals(15,first.items().size());assertEquals(4,first.totalPages());
        var last=history.page(author,"","","",99);
        assertEquals(3,last.page());assertEquals(6,last.items().size());
        var result=history.page(author,Integer.toString(old),"WRONG_ANSWER","PYTHON",0);
        assertEquals(1,result.matches());assertEquals(old,result.items().getFirst().get("problem_number"));
        assertEquals(50,result.accepted());assertEquals(List.of("PYTHON"),result.languages());
        var exported=history.exportBatch(author,"","WRONG_ANSWER","PYTHON",null);
        assertEquals(1,exported.size());
        assertFalse(exported.getFirst().containsKey("source_code"));
        assertFalse(response.body().contains("원문"));
        String path="/api/submissions/"+exported.getFirst().get("id")+"/source";
        var ownCode=get(path,author);
        assertEquals(200,ownCode.statusCode());
        assertEquals(code,json.readTree(ownCode.body()).path("data").asString());
        assertTrue(ownCode.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        assertEquals(401,get(path,null).statusCode());
        assertEquals(404,get(path,other).statusCode());
        assertEquals(404,get(path,admin).statusCode());
        assertTrue(history.exportBatch(author,"","","",((Number)exported.getFirst().get("id")).longValue()).isEmpty());
        assertEquals(0,history.page(other,"","","",0).matches());
        assertTrue(history.exportBatch(other,"","","",null).isEmpty());
    }
    ProblemRequests.Write draft(){
        return new ProblemRequests.Write("테스트 문제 "+UUID.randomUUID(),"본문","입력","출력","제한","ELITE",5,1000,128,"FUNCTION",
            List.of(new ProblemRequests.Example("example","true","설명")),
            List.of(new ProblemRequests.TestCase(functionInput(),"true")),null,null,null,null,
            List.of(new ProblemRequests.ReferenceSolution("PYTHON","solution.py","def sol(matrix,target): return True")),null,"PUBLIC");
    }
    private String functionInput() {
        String row="["+String.join(",",Collections.nCopies(15,"0"))+"]";
        return "{\"matrix\":["+String.join(",",Collections.nCopies(15,row))+"],\"target\":[7,7]}";
    }
    private void tickUntilTerminal(JudgeWorker worker,long targetId) {
        // 공유 큐의 선행 제출을 순서대로 처리하되, 손상된 큐에서 무한 반복하지 않습니다.
        long queuedAhead=db.queryForObject(
            "SELECT COUNT(*) FROM submissions WHERE status='QUEUED' AND id<=?",Long.class,targetId);
        int maxTicks=(int)Math.min(64L,queuedAhead+3L);
        for(int attempt=0;attempt<maxTicks;attempt++) {
            String status=db.queryForObject("SELECT status FROM submissions WHERE id=?",String.class,targetId);
            if(!"QUEUED".equals(status) && !"RUNNING".equals(status)) return;
            worker.tick();
        }
        String status=db.queryForObject("SELECT status FROM submissions WHERE id=?",String.class,targetId);
        assertFalse("QUEUED".equals(status) || "RUNNING".equals(status),
            "submission "+targetId+" did not finish after "+maxTicks+" ticks (status="+status+")");
    }
    private ProblemRequests.Write withFunctionTest(String input,String expected) {
        var r=draft();
        return new ProblemRequests.Write(r.title(),r.description(),r.inputDescription(),r.outputDescription(),
            r.constraints(),r.rankType(),r.rankInt(),r.timeLimitMs(),r.memoryLimitMb(),r.executionMode(),
            r.examples(),List.of(new ProblemRequests.TestCase(input,expected)),null,null,null,null,
            r.referenceSolutions(),null,"PUBLIC");
    }
    @Test void editorAndMarkdownAssetsArePublicButPrivateLocalFilesAreNot() throws Exception {
        for (String path:List.of("/code-editor.js","/markdown.js","/vendor/marked.umd.js")) {
            var response=get(path,null);
            assertEquals(200,response.statusCode(),path);
            assertTrue(response.body().length()>100,path);
        }
        for (String path:List.of("/pw.txt","/.local/run/cobweb-local/config.env"))
            assertEquals(401,get(path,null).statusCode(),path);
    }
    @Test void functionTestsRequireTheSharedLanguageInputContract() {
        int number=problems.create(draft(),author);
        for (var invalid:List.of(
            withFunctionTest("{\"matrix\":[],\"target\":[7,7]}","true"),
            withFunctionTest(functionInput().replaceFirst("0","2"),"true"),
            withFunctionTest(functionInput().replace("[7,7]","[15,7]"),"true"),
            withFunctionTest(functionInput(),"TRUE"))) {
            var createError=assertThrows(ResponseStatusException.class,()->problems.create(invalid,author));
            assertEquals(400,createError.getStatusCode().value());
            var updateError=assertThrows(ResponseStatusException.class,()->problems.update(number,invalid,author));
            assertEquals(400,updateError.getStatusCode().value());
        }
        assertEquals("FUNCTION",problems.load(number,author).get("execution_mode"));
    }
    @Test void legacyFunctionTestsStayPythonOnlyWhileCompatibleProblemsKeepAllLanguages() throws Exception {
        assertEquals(new HashSet<>(Language.forMode("FUNCTION")),
            new HashSet<>((List<?>)problems.detail(1000,other).get("languages")));
        int number=problems.create(draft(),author);
        long pid=((Number)problems.load(number,author).get("id")).longValue();
        db.update("UPDATE problem_test_cases SET input_data=? WHERE problem_id=?",
            "{\"matrix\":[],\"target\":[7,7]}",pid);
        db.update("UPDATE problems SET function_abi_compatible=FALSE WHERE id=?",pid);
        problems.requestReview(number,author);
        problems.review(number,new ProblemRequests.Review("PUBLISHED","레거시 검증"),admin);
        var detail=json.readTree(get("/api/problems/"+number,null).body()).get("data");
        assertEquals(1,detail.get("languages").size());
        assertEquals("PYTHON",detail.get("languages").get(0).asText());
        var error=assertThrows(ResponseStatusException.class,()->submissions.submit(number,
            "bool sol(const int m[15][15],int r,int c){return true;}",Language.C,other));
        assertEquals(400,error.getStatusCode().value());
        long accepted=submissions.submit(number,"def sol(matrix,target): return True",Language.PYTHON,other);
        db.update("UPDATE submissions SET status='SYSTEM_ERROR' WHERE id=?",accepted);
    }
    HttpResponse<String> get(String path,CustomUserDetails user)throws Exception{
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+path));
        if(user!=null)request.header("Authorization","Bearer "+jwt.generateAccessToken(user.getUserId(),user.getUsername(),user.getUser().getRole().name(),0));
        return HttpClient.newHttpClient().send(request.GET().build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void permissionsReviewAndPrivateTests()throws Exception{
        int number=problems.create(draft(),author);
        assertTrue(number>=1000);
        assertEquals(404,get("/api/problems/"+number,other).statusCode());
        assertEquals(404,get("/api/problems/"+number,null).statusCode());
        assertEquals(200,get("/api/problems/"+number,author).statusCode());
        assertThrows(ResponseStatusException.class,()->problems.update(number,draft(),other));
        problems.requestReview(number,author);
        assertThrows(ResponseStatusException.class,()->problems.review(number,new ProblemRequests.Review("PUBLISHED",""),author));
        problems.review(number,new ProblemRequests.Review("PUBLISHED","확인"),admin);
        var response=get("/api/problems/"+number,null);
        assertEquals(200,response.statusCode());
        assertFalse(response.body().contains("expected_output"));
        assertFalse(response.body().contains("test_cases"));
        assertTrue(response.body().contains("examples"));
        assertThrows(ResponseStatusException.class,()->problems.update(number,draft(),author));
    }
    @Test void queueFinalizationIsIdempotentAndSolvesCountOnce(){
        int number=problems.create(draft(),author);
        problems.requestReview(number,author);
        problems.review(number,new ProblemRequests.Review("PUBLISHED",""),admin);
        long pid=((Number)problems.load(number,author).get("id")).longValue();
        for(int i=0;i<2;i++){
            long id=submissions.submit(number,"def sol(matrix,target): return True",other);
            // 다른 테스트의 QUEUED 작업과 독립적으로 이 제출만 활성화합니다.
            String token=UUID.randomUUID().toString();
            db.update("UPDATE submissions SET status='RUNNING',judge_token=?,claimed_at=CURRENT_TIMESTAMP WHERE id=?",token,id);
            var s=db.queryForMap("SELECT * FROM submissions WHERE id=?",id);
            var test=submissions.cases(pid).getFirst();
            var result=List.of(new SubmissionService.JudgeResult(((Number)test.get("id")).longValue(),"ACCEPTED",10));
            submissions.finish(s,result);submissions.finish(s,result);
            assertEquals("ACCEPTED",submissions.detail(id,other).get("status"));
            assertThrows(ResponseStatusException.class,()->submissions.detail(id,author));
        }
        assertEquals(1,db.queryForObject("SELECT solved_count FROM users WHERE id=?",Integer.class,other.getUserId()));
        assertEquals(2,db.queryForObject("SELECT accepted_count FROM problems WHERE id=?",Integer.class,pid));
        assertEquals(2,db.queryForObject("SELECT submit_count FROM users WHERE id=?",Integer.class,other.getUserId()));
    }
    @Test void publicEntryPointsUseTheSameSinglePage() throws Exception {
        // 프로덕션 React 산출물을 실제 HTTP로 확인합니다. API 인증은 그대로 유지합니다.
        var canonical=get("/ui/index.html",null);
        assertEquals(200,canonical.statusCode());
        assertTrue(canonical.body().contains("/ui/assets/"));
        assertTrue(canonical.body().contains("id=\"root\""));
        for(String path:List.of("/","/app.html","/create","/admin","/groups","/community","/notices",
                "/login","/problems/1000","/groups/1/contests/1","/admin/community/1","/submissions/1")) {
            var response=get(path,null);
            assertEquals(200,response.statusCode(),path);
            assertEquals(canonical.body(),response.body(),path);
        }
        assertFalse(new org.springframework.core.io.ClassPathResource("static/app.html").exists());
        assertEquals(200,get("/legacy",null).statusCode());
        var asset=java.util.regex.Pattern.compile("src=\"(/ui/assets/[^\"]+\\.js)\"").matcher(canonical.body());
        assertTrue(asset.find());
        assertEquals(200,get(asset.group(1),null).statusCode());
        assertEquals(401,get("/api/admin/problems",null).statusCode());
        assertEquals(401,get("/pw.txt",null).statusCode());
    }
    @Test void unauthenticatedSubmissionAndInvalidInputAreRejected()throws Exception{
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/submissions"))
            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString("{\"problemNumber\":1000,\"sourceCode\":\"print(1)\"}")).build();
        int status=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString()).statusCode();
        assertTrue(status==401||status==403);
        assertEquals(200,get("/app.html",null).statusCode());
        assertEquals(200,get("/api/ranking",null).statusCode());
    }
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="DOCKER_JUDGE_TEST",matches="true")
    void chainLaserHttpSubmissionRunsAllPrivateCases() throws Exception {
        // 단발 tick이면 먼저 들어온 다른 제출만 처리하고 이 테스트의 결과가 QUEUED로 남습니다.
        long olderId=submissions.submit(publishedLanguageProblem("STDIN"),"print(5)",Language.PYTHON,author);
        // 테스트 정답 구현은 발사점을 BFS로 순회합니다. 시드 정답 생성의 행/열 확장 방식과 독립적입니다.
        String code="""
            from collections import deque
            def sol(matrix, target):
                queue = deque([(7, 7)])
                emitted = {(7, 7)}
                while queue:
                    r, c = queue.popleft()
                    if (r, c) == target:
                        return True
                    for dr, dc in ((1,0),(-1,0),(0,1),(0,-1)):
                        nr, nc = r + dr, c + dc
                        while 0 <= nr < 15 and 0 <= nc < 15:
                            if (nr, nc) == target:
                                return True
                            if matrix[nr][nc] == 1 and (nr,nc) not in emitted:
                                emitted.add((nr,nc))
                                queue.append((nr,nc))
                            nr, nc = nr + dr, nc + dc
                return False
            """;
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/submissions"))
            .header("Content-Type","application/json")
            .header("Authorization","Bearer "+jwt.generateAccessToken(other.getUserId(),other.getUsername(),"USER",0))
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("problemNumber",1000,"sourceCode",code)))).build();
        var response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(200,response.statusCode(),response.body());
        long id=json.readTree(response.body()).get("data").asLong();
        assertTrue(olderId<id);
        tickUntilTerminal(new JudgeWorker(submissions,dockerJudge),id);
        assertEquals("ACCEPTED",submissions.detail(olderId,author).get("status"));
        var result=submissions.detail(id,other);
        assertEquals("ACCEPTED",result.get("status"),result.toString());
        assertEquals(10,((List<?>)result.get("cases")).size());
        assertEquals(1,db.queryForObject("SELECT solved_count FROM users WHERE id=?",Integer.class,other.getUserId()));
    }
    @Test void simultaneousCreationAllocatesDistinctNumbers() throws Exception {
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
            var first=executor.submit(()->problems.create(draft(),author));
            var second=executor.submit(()->problems.create(draft(),other));
            assertNotEquals(first.get(),second.get());
        }
    }
    @Test void profileUpdateValidatesGithubAndHidesEmail() throws Exception {
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/me"))
            .header("Authorization","Bearer "+jwt.generateAccessToken(author.getUserId(),author.getUsername(),"USER",0))
            .header("Content-Type","application/json")
            .method("PATCH",HttpRequest.BodyPublishers.ofString("{\"bio\":\"안녕하세요\",\"githubUrl\":\"javascript:alert(1)\"}")).build();
        var response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(400,response.statusCode());
        var profile=get("/api/me",author);
        assertEquals(200,profile.statusCode());
        assertFalse(profile.body().contains("password"));
        assertFalse(profile.body().contains("email"));
    }
    @Test void tokenMustMatchCurrentAccountId() throws Exception {
        // 삭제 후 같은 아이디로 재가입한 계정을 이전 계정의 토큰으로 인증하면 안 됩니다.
        String token=jwt.generateAccessToken(other.getUserId(),author.getUsername(),"USER",0);
        assertTrue(Set.of(401,403).contains(getWithToken("/api/me",token).statusCode()));
    }
    @Test void missingAccountTokenDoesNotBreakPublicRequests() throws Exception {
        String token=jwt.generateAccessToken(author.getUserId(),"missing_"+UUID.randomUUID(),"USER",0);
        assertEquals(200,getWithToken("/api/problems",token).statusCode());
        assertTrue(Set.of(401,403).contains(getWithToken("/api/me",token).statusCode()));
    }
    HttpResponse<String> getWithToken(String path,String token) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+path))
            .header("Authorization","Bearer "+token).GET().build(),HttpResponse.BodyHandlers.ofString());
    }
    String refreshCookie(org.springframework.mock.web.MockHttpServletResponse response) {
        return response.getHeader("Set-Cookie").split(";",2)[0].substring("refreshToken=".length());
    }
    @Test void refreshTokensAreUniqueEvenWhenIssuedImmediately(){
        var tokens=new HashSet<String>();
        for(int i=0;i<20;i++)assertTrue(tokens.add(jwt.generateRefreshToken(author.getUserId())));
    }
    @Test void logoutImmediatelyRevokesAccessToken() throws Exception {
        String oldToken=jwt.generateAccessToken(author.getUserId(),author.getUsername(),"USER",0);
        assertEquals(200,getWithToken("/api/me",oldToken).statusCode());
        auth.logout(author.getUserId(),new org.springframework.mock.web.MockHttpServletResponse());
        assertTrue(Set.of(401,403).contains(getWithToken("/api/me",oldToken).statusCode()));
        String newToken=jwt.generateAccessToken(author.getUserId(),author.getUsername(),"USER",1);
        assertEquals(200,getWithToken("/api/me",newToken).statusCode());
    }
    @Test void passwordResetImmediatelyRevokesAccessToken() throws Exception {
        String oldToken=jwt.generateAccessToken(author.getUserId(),author.getUsername(),"USER",0);
        assertEquals(200,getWithToken("/api/me",oldToken).statusCode());
        String resetToken=UUID.randomUUID().toString();
        db.update("INSERT INTO password_reset(user_id,reset_token,expires_at) VALUES(?,?,?)",
            author.getUserId(),com.drewdrew0414.global.security.TokenHash.sha256(resetToken),
            java.time.LocalDateTime.now().plusMinutes(30));
        passwordReset.confirmReset(resetToken,"new-password");
        assertTrue(Set.of(401,403).contains(getWithToken("/api/me",oldToken).statusCode()));
    }
    @Test void authRateLimitIsAtomicAcrossConcurrentRequests() throws Exception {
        String identity="rate-"+UUID.randomUUID();
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first=executor.submit(()->authRateLimit.hit("test",identity,1,java.time.Duration.ofMinutes(10)));
            var second=executor.submit(()->authRateLimit.hit("test",identity,1,java.time.Duration.ofMinutes(10)));
            int allowed=0,blocked=0;
            for(var future:List.of(first,second)) {
                try { future.get(); allowed++; }
                catch(java.util.concurrent.ExecutionException e) {
                    assertInstanceOf(com.drewdrew0414.domain.user.exception.TooManyAuthAttemptsException.class,e.getCause());
                    blocked++;
                }
            }
            assertEquals(1,allowed);
            assertEquals(1,blocked);
        }
    }
    @Test void verificationAttemptsAreLimitedEvenWhenCodeIsWrong() {
        String email="rate-"+UUID.randomUUID()+"@example.com";
        for(int i=0;i<10;i++)assertThrows(
            com.drewdrew0414.domain.user.exception.EmailVerificationNotFoundException.class,
            ()->emailVerification.verifyCode(email,"00000000",
                com.drewdrew0414.domain.user.entity.VerificationPurpose.JOIN));
        assertThrows(com.drewdrew0414.domain.user.exception.TooManyAuthAttemptsException.class,
            ()->emailVerification.verifyCode(email,"00000000",
                com.drewdrew0414.domain.user.entity.VerificationPurpose.JOIN));
    }
    @Test void concurrentCodeExchangeIssuesOnlyOneResetToken() throws Exception {
        String email="code-"+UUID.randomUUID()+"@example.com";
        db.update("UPDATE users SET email=? WHERE id=?",email,author.getUserId());
        db.update("INSERT INTO email_verifications(email,code_hash,purpose,expires_at) VALUES(?,?,'PASSWORD_RESET',?)",
            email,emailCodeHash.hash(email,com.drewdrew0414.domain.user.entity.VerificationPurpose.PASSWORD_RESET,"12345678"),
            java.time.LocalDateTime.now().plusMinutes(5));
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first=executor.submit(()->passwordReset.verifyCodeAndIssueToken(email,"12345678"));
            var second=executor.submit(()->passwordReset.verifyCodeAndIssueToken(email,"12345678"));
            int allowed=0,blocked=0;
            for(var future:List.of(first,second)) {
                try { assertNotNull(future.get()); allowed++; }
                catch(java.util.concurrent.ExecutionException e) {
                    assertTrue(e.getCause() instanceof com.drewdrew0414.domain.user.exception.EmailVerificationNotFoundException
                        || e.getCause() instanceof com.drewdrew0414.domain.user.exception.EmailNotVerifiedException,e.getCause().toString());
                    blocked++;
                }
            }
            assertEquals(1,allowed);
            assertEquals(1,blocked);
        }
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM password_reset WHERE user_id=?",Integer.class,author.getUserId()));
    }
    @Test void refreshAndResetTokensAreNotStoredInPlaintext() {
        db.update("UPDATE users SET password=?,email=? WHERE id=?",encoder.encode("correct-password"),
            "member-"+UUID.randomUUID()+"@example.com",author.getUserId());
        var response=new org.springframework.mock.web.MockHttpServletResponse();
        auth.login(author.getUsername(),"correct-password","127.0.0.1","test",response);
        String rawRefresh=refreshCookie(response);
        String storedRefresh=db.queryForObject("SELECT token FROM refresh_token WHERE user_id=?",String.class,author.getUserId());
        assertNotEquals(rawRefresh,storedRefresh);
        assertEquals(com.drewdrew0414.global.security.TokenHash.sha256(rawRefresh),storedRefresh);
        auth.reissue(rawRefresh,new org.springframework.mock.web.MockHttpServletResponse());

        String email=db.queryForObject("SELECT email FROM users WHERE id=?",String.class,author.getUserId());
        db.update("INSERT INTO email_verifications(email,code_hash,purpose,is_verified,expires_at) VALUES(?,?,'PASSWORD_RESET',TRUE,?)",
            email,emailCodeHash.hash(email,com.drewdrew0414.domain.user.entity.VerificationPurpose.PASSWORD_RESET,"12345678"),
            java.time.LocalDateTime.now().plusMinutes(5));
        String rawReset=passwordReset.verifyCodeAndIssueToken(email,"12345678");
        String storedReset=db.queryForObject("SELECT reset_token FROM password_reset WHERE user_id=? ORDER BY id DESC LIMIT 1",
            String.class,author.getUserId());
        assertNotEquals(rawReset,storedReset);
        assertEquals(com.drewdrew0414.global.security.TokenHash.sha256(rawReset),storedReset);
        passwordReset.confirmReset(rawReset,"new-password");
        assertThrows(com.drewdrew0414.domain.user.exception.InvalidResetTokenException.class,()->
            passwordReset.confirmReset(rawReset,"replayed-password"));
    }
    @Test void failedLoginIsRecordedDespiteAuthenticationException(){
        db.update("UPDATE users SET password=? WHERE id=?",encoder.encode("correct-password"),author.getUserId());
        assertThrows(com.drewdrew0414.domain.user.exception.PasswordMismatchException.class,()->
            auth.login(author.getUsername(),"wrong-password","127.0.0.1","test",new org.springframework.mock.web.MockHttpServletResponse()));
        assertEquals(1,db.queryForObject("SELECT login_failed_count FROM users WHERE id=?",Integer.class,author.getUserId()));
    }
    @Test void oversizedLoginNameIsRejectedBeforeAuditInsert() throws Exception {
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/auth/login"))
            .header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                "username","x".repeat(17),"password","wrong-password")))).build();
        var response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(400,response.statusCode(),response.body());
    }
    @Test void stoppedAccountCannotRefreshTokens(){
        String token=jwt.generateRefreshToken(author.getUserId());
        db.update("INSERT INTO refresh_token(user_id,token,expires_at) VALUES(?,?,((clock_timestamp() AT TIME ZONE 'UTC') + INTERVAL '1 day'))",
            author.getUserId(),com.drewdrew0414.global.security.TokenHash.sha256(token));
        db.update("UPDATE users SET status='STOPPED' WHERE id=?",author.getUserId());
        assertThrows(com.drewdrew0414.domain.user.exception.BannedUserException.class,()->
            auth.reissue(token,new org.springframework.mock.web.MockHttpServletResponse()));
    }
    @Test void nullTestCaseIsBadRequestInsteadOfServerError() throws Exception {
        var body=json.readTree(json.writeValueAsString(draft()));
        ((tools.jackson.databind.node.ObjectNode)body).putArray("tests").addNull();
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/problems"))
            .header("Content-Type","application/json")
            .header("Authorization","Bearer "+jwt.generateAccessToken(author.getUserId(),author.getUsername(),"USER",0))
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        assertEquals(400,HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString()).statusCode());
    }
    @Test void invalidNumericParametersReturnBadRequest() throws Exception {
        assertEquals(400,get("/api/problems/not-a-number",null).statusCode());
        assertEquals(400,get("/api/ranking?page=abc",null).statusCode());
    }
    @Test void refreshRotationInvalidatesPreviousToken(){
        db.update("UPDATE users SET password=? WHERE id=?",encoder.encode("correct-password"),author.getUserId());
        var loginResponse=new org.springframework.mock.web.MockHttpServletResponse();
        auth.login(author.getUsername(),"correct-password","127.0.0.1","test",loginResponse);
        String previous=refreshCookie(loginResponse);
        var rotatedResponse=new org.springframework.mock.web.MockHttpServletResponse();
        auth.reissue(previous,rotatedResponse);
        String current=refreshCookie(rotatedResponse);
        assertNotEquals(previous,current);
        assertEquals(com.drewdrew0414.global.security.TokenHash.sha256(current),
            db.queryForObject("SELECT token FROM refresh_token WHERE user_id=?",String.class,author.getUserId()));
        assertThrows(com.drewdrew0414.domain.user.exception.InvalidTokenException.class,()->
            auth.reissue(previous,new org.springframework.mock.web.MockHttpServletResponse()));
    }
    @Test void simultaneousRefreshUseHasOneWinner() throws Exception {
        db.update("UPDATE users SET password=? WHERE id=?",encoder.encode("correct-password"),author.getUserId());
        var loginResponse=new org.springframework.mock.web.MockHttpServletResponse();
        auth.login(author.getUsername(),"correct-password","127.0.0.1","test",loginResponse);
        String original=refreshCookie(loginResponse);
        var start=new java.util.concurrent.CountDownLatch(1);
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<String> attempt=()->{
                start.await();
                try {
                    var response=new org.springframework.mock.web.MockHttpServletResponse();
                    auth.reissue(original,response);
                    return refreshCookie(response);
                } catch(com.drewdrew0414.domain.user.exception.InvalidTokenException expected) {
                    return null;
                }
            };
            var first=executor.submit(attempt);
            var second=executor.submit(attempt);
            start.countDown();
            String a=first.get(15,java.util.concurrent.TimeUnit.SECONDS);
            String b=second.get(15,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(1,(a==null?0:1)+(b==null?0:1));
            String rotated=a!=null?a:b;
            assertEquals(com.drewdrew0414.global.security.TokenHash.sha256(rotated),
                db.queryForObject("SELECT token FROM refresh_token WHERE user_id=?",String.class,author.getUserId()));
        }
    }
    @Test void clientCannotForgeLoginAuditAddress() throws Exception {
        db.update("UPDATE users SET password=? WHERE id=?",encoder.encode("correct-password"),author.getUserId());
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/auth/login"))
            .header("Content-Type","application/json")
            .header("X-Forwarded-For","203.0.113.77")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                Map.of("username",author.getUsername(),"password","wrong-password")))).build();
        var response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        assertTrue(response.statusCode()>=400 && response.statusCode()<500,response.body());
        String recorded=db.queryForObject("SELECT client_ip FROM users_log WHERE user_id=? ORDER BY id DESC LIMIT 1",
                String.class,author.getUserId());
        assertEquals("127.0.0.1",recorded,"인증되지 않은 전달 헤더를 감사 로그 IP로 신뢰하면 안 됩니다.");
    }
    @Test void verifiedEmailDoesNotAuthorizeAnUnrelatedSignupRequest() throws Exception {
        String email="owner-"+UUID.randomUUID()+"@example.invalid";
        String name="s"+UUID.randomUUID().toString().replace("-", "").substring(0,12);
        // 실제 메일 전송 대신 테스트용 코드만 저장하고 소유자의 코드 확인을 서비스로 수행합니다.
        db.update("INSERT INTO email_verifications(email,code_hash,purpose,expires_at) VALUES(?,?,'JOIN',?)",
            email,emailCodeHash.hash(email,com.drewdrew0414.domain.user.entity.VerificationPurpose.JOIN,"83920174"),
            java.time.LocalDateTime.now().plusMinutes(5));
        emailVerification.verifyCode(email,"83920174",com.drewdrew0414.domain.user.entity.VerificationPurpose.JOIN);
        var body=new HashMap<String,Object>(Map.of("username",name,"email",email,"password","new-password",
            "acceptedTermsVersion",com.drewdrew0414.domain.user.service.ServiceTerms.VERSION));
        // 다른 익명 브라우저는 이메일 주소만 알 뿐 인증 코드를 갖고 있지 않습니다.
        assertEquals(400,signup(body).statusCode(),"이메일의 전역 verified 플래그만으로 타인 요청이 가입에 성공했습니다.");
        body.put("verificationCode","00000000");
        assertEquals(400,signup(body).statusCode());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM users WHERE email=?",Integer.class,email));
        body.put("verificationCode","83920174");
        body.remove("acceptedTermsVersion");
        assertEquals(400, signup(body).statusCode());
        body.put("acceptedTermsVersion", "obsolete");
        assertEquals(400, signup(body).statusCode());
        body.put("acceptedTermsVersion", com.drewdrew0414.domain.user.service.ServiceTerms.VERSION);
        var legitimate=signup(body);
        assertEquals(200,legitimate.statusCode(),legitimate.body());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM users WHERE email=?",Integer.class,email));
    }
    private ProblemRequests.Write languageDraft(String mode) {
        String input=mode.equals("SQL")?"CREATE TABLE numbers(v INTEGER); INSERT INTO numbers VALUES(2),(3);":
            mode.equals("FUNCTION")?functionInput():"2 3\n";
        String language=mode.equals("SQL")?"SQL":"PYTHON";
        String reference=mode.equals("SQL")?"SELECT SUM(v) FROM numbers;":
            mode.equals("FUNCTION")?"def sol(matrix,target): return True":"print(sum(map(int,input().split())))";
        return new ProblemRequests.Write("언어 검증 "+mode+" "+UUID.randomUUID(),"본문","입력","출력","제한","ELITE",5,3000,256,mode,
            List.of(new ProblemRequests.Example("2 3","5","")),
            List.of(new ProblemRequests.TestCase(input,mode.equals("FUNCTION")?"true":"5")),null,null,null,null,
            List.of(new ProblemRequests.ReferenceSolution(language,mode.equals("SQL")?"solution.sql":"solution.py",reference)),null,"PUBLIC");
    }
    private int publishedLanguageProblem(String mode) {
        int number=problems.create(languageDraft(mode),author);
        problems.requestReview(number,author);
        problems.review(number,new ProblemRequests.Review("PUBLISHED","검증"),admin);
        return number;
    }
    private HttpResponse<String> submitLanguage(int number,String language,String source) throws Exception {
        var body=new HashMap<String,Object>(Map.of("problemNumber",number,"sourceCode",source));
        if(language!=null)body.put("language",language);
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/submissions"))
            .header("Content-Type","application/json")
            .header("Authorization","Bearer "+jwt.generateAccessToken(other.getUserId(),other.getUsername(),"USER",0))
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void languageCatalogAndModeChangesStayConsistent() throws Exception {
        var response=get("/api/languages",null);
        assertEquals(200,response.statusCode());
        assertEquals(Language.values().length,json.readTree(response.body()).get("data").size());
        int number=problems.create(languageDraft("STDIN"),author);
        for(String mode:List.of("STDIN","SQL","FUNCTION","STDIN")) {
            problems.update(number,languageDraft(mode),author);
            var detail=json.readTree(get("/api/problems/"+number,author).body()).get("data");
            var allowed=new HashSet<String>();detail.get("languages").forEach(v->allowed.add(v.asText()));
            assertEquals(new HashSet<>(Language.forMode(mode)),allowed);
        }
    }
    @Test void languageIsValidatedAndStoredByHttpApi() throws Exception {
        int stdin=publishedLanguageProblem("STDIN"),sql=publishedLanguageProblem("SQL"),function=publishedLanguageProblem("FUNCTION");
        for(Language language:Language.values()) {
            var response=submitLanguage(language==Language.SQL?sql:stdin,language.name(),"test source");
            assertEquals(200,response.statusCode(),response.body());
            long id=json.readTree(response.body()).get("data").asLong();
            assertEquals(language.name(),db.queryForObject("SELECT language FROM submissions WHERE id=?",String.class,id));
            assertEquals(language.name(),json.readTree(get("/api/submissions/"+id,other).body()).get("data").get("language").asText());
            // 이 테스트는 접수/저장만 확인합니다. 실행 테스트와 경쟁하지 않게 자신의 픽스처만 종료합니다.
            db.update("UPDATE submissions SET status='SYSTEM_ERROR' WHERE id=?",id);
        }
        for(String invalid:List.of("BASH","python","C;echo injected","../main",""))
            assertEquals(400,submitLanguage(stdin,invalid,"test").statusCode());
        assertEquals(400,submitLanguage(stdin,"SQL","SELECT 1").statusCode());
        assertEquals(400,submitLanguage(sql,"JAVA","test").statusCode());
        assertEquals(400,submitLanguage(function,"UMJUNSIK","어떻게\n이 사람이름이냐ㅋㅋ").statusCode());
        var functionCpp=submitLanguage(function,"CPP","test");
        assertEquals(200,functionCpp.statusCode(),functionCpp.body());
        db.update("UPDATE submissions SET status='SYSTEM_ERROR' WHERE id=?",
            json.readTree(functionCpp.body()).get("data").asLong());
        var legacy=submitLanguage(function,null,"def sol(matrix,target): return True");
        assertEquals(200,legacy.statusCode());
        long id=json.readTree(legacy.body()).get("data").asLong();
        assertEquals("PYTHON",db.queryForObject("SELECT language FROM submissions WHERE id=?",String.class,id));
        db.update("UPDATE submissions SET status='SYSTEM_ERROR' WHERE id=?",id);
    }
    @Test void allSixteenStdinReferenceSolutionsSurviveHttpValidationAndPrivateEditorRoundTrip() throws Exception {
        var base=languageDraft("STDIN");
        var allowed=Language.forMode("STDIN");
        var references=allowed.stream().map(language->new ProblemRequests.ReferenceSolution(
            language,Language.parse(language).fileName(),"reference source")).toList();
        var draft=new ProblemRequests.Write(base.title(),base.description(),base.inputDescription(),base.outputDescription(),
            base.constraints(),base.rankType(),base.rankInt(),base.timeLimitMs(),base.memoryLimitMb(),base.executionMode(),
            base.examples(),base.tests(),allowed,base.tags(),base.sourceName(),base.sourceUrl(),references,null,"PUBLIC");
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/problems"))
            .header("Content-Type","application/json")
            .header("Authorization","Bearer "+jwt.generateAccessToken(author.getUserId(),author.getUsername(),"USER",0))
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(draft))).build();
        var response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(200,response.statusCode(),response.body());
        int number=json.readTree(response.body()).get("data").asInt();
        var edit=json.readTree(get("/api/problems/"+number+"/edit",author).body()).get("data");
        assertEquals(16,edit.get("languages").size());
        assertEquals(16,edit.get("referenceSolutions").size());
        var filenames=new HashSet<String>();
        edit.get("referenceSolutions").forEach(reference->filenames.add(reference.get("fileName").asText()));
        assertTrue(filenames.containsAll(List.of("main.pas","main.php","main.dart","main.umm")));
    }

    @Test void additionalLanguageMigrationPreservesFunctionAndSqlBoundaries() {
        assertEquals(1,db.queryForObject(
            "SELECT COUNT(*) FROM flyway_schema_history WHERE version='1' AND success=TRUE",Integer.class));
        assertEquals(3,db.queryForObject("""
            SELECT COUNT(*) FROM problem_languages l JOIN problems p ON p.id=l.problem_id
            WHERE p.problem_number=1000 AND l.language IN ('PASCAL','PHP','DART')
            """,Integer.class));
        assertEquals(0,db.queryForObject("""
            SELECT COUNT(*) FROM problem_languages l JOIN problems p ON p.id=l.problem_id
            WHERE l.language='UMJUNSIK' AND p.execution_mode<>'STDIN'
            """,Integer.class));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="DOCKER_JUDGE_TEST",matches="true")
    void newLanguagesRunThroughHttpAndWorker() throws Exception {
        int stdin=publishedLanguageProblem("STDIN"),function=publishedLanguageProblem("FUNCTION");
        var worker=new JudgeWorker(submissions,dockerJudge);
        record Sample(String mode,Language language,String source) {}
        for(var sample:List.of(
            new Sample("STDIN",Language.PASCAL,"program Main; var a,b: LongInt; begin Read(a,b); WriteLn(a+b); end."),
            new Sample("STDIN",Language.PHP,"<?php $v=preg_split('/\\s+/',trim(stream_get_contents(STDIN))); echo ((int)$v[0]+(int)$v[1]).PHP_EOL;"),
            new Sample("STDIN",Language.DART,"import 'dart:io'; void main(){final v=stdin.readLineSync()!.trim().split(RegExp(r'\\s+')).map(int.parse).toList(); print(v[0]+v[1]);}"),
            new Sample("STDIN",Language.UMJUNSIK,"어떻게\n엄식?\n어엄식?\n동탄어어?준........\n엄어.\n어엄어어,\n준....\n식어!\n이 사람이름이냐ㅋㅋ"),
            new Sample("FUNCTION",Language.PASCAL,"function sol(const matrix: TMatrix; const target: TTarget): Boolean; begin sol := True; end;"),
            new Sample("FUNCTION",Language.PHP,"<?php function sol(array $matrix,array $target): bool { return true; }"),
            new Sample("FUNCTION",Language.DART,"bool sol(List<List<int>> matrix,List<int> target) => true;"))) {
            var response=submitLanguage(sample.mode().equals("STDIN")?stdin:function,sample.language().name(),sample.source());
            assertEquals(200,response.statusCode(),response.body());
            long id=json.readTree(response.body()).get("data").asLong();
            tickUntilTerminal(worker,id);
            var detail=json.readTree(get("/api/submissions/"+id,other).body()).get("data");
            assertEquals("ACCEPTED",detail.get("status").asText(),sample.language()+" "+sample.mode()+": "+detail);
            assertEquals("ACCEPTED",detail.get("cases").get(0).get("status").asText());
            var lease=db.queryForMap("SELECT judge_attempts,judge_token,judge_heartbeat_at FROM submissions WHERE id=?",id);
            assertEquals(1,((Number)lease.get("judge_attempts")).intValue());
            assertNull(lease.get("judge_token"));
            assertNull(lease.get("judge_heartbeat_at"));
        }
    }
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="DOCKER_JUDGE_TEST",matches="true")
    void realWorkerHandlesCompiledSqlAndCompilationFailure() throws Exception {
        int stdin=publishedLanguageProblem("STDIN"),sql=publishedLanguageProblem("SQL");
        var worker=new JudgeWorker(submissions,dockerJudge);
        for(var sample:List.of(
                List.of("JAVA","import java.util.*;public class Main{public static void main(String[]a){Scanner s=new Scanner(System.in);System.out.println(s.nextInt()+s.nextInt());}}","ACCEPTED"),
                List.of("SQL","SELECT SUM(v) FROM numbers","ACCEPTED"),
                List.of("CPP","this is invalid C++ @@@","COMPILATION_ERROR"))) {
            var response=submitLanguage(sample.getFirst().equals("SQL")?sql:stdin,sample.getFirst(),sample.get(1));
            assertEquals(200,response.statusCode(),response.body());
            long id=json.readTree(response.body()).get("data").asLong();
            tickUntilTerminal(worker,id);
            var detail=json.readTree(get("/api/submissions/"+id,other).body()).get("data");
            assertEquals(sample.get(2),detail.get("status").asText(),detail.toString());
            assertEquals(sample.get(2),detail.get("cases").get(0).get("status").asText());
        }
    }
    private HttpResponse<String> signup(Map<String,Object> body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/auth/signup"))
            .header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void oversizedUserAgentCannotEraseFailedLoginAudit() throws Exception {
        db.update("UPDATE users SET password=? WHERE id=?",encoder.encode("correct-password"),author.getUserId());
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/auth/login"))
            .header("Content-Type","application/json").header("User-Agent","x".repeat(600))
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                Map.of("username",author.getUsername(),"password","wrong-password")))).build();
        assertEquals(401,HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(1,db.queryForObject("SELECT login_failed_count FROM users WHERE id=?",Integer.class,author.getUserId()));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM users_log WHERE user_id=?",Integer.class,author.getUserId()));
    }
}
