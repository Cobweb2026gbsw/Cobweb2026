package com.drewdrew0414.domain.community;

import com.drewdrew0414.global.openai.StudyAssistGateway;
import com.drewdrew0414.global.security.jwt.JwtTokenProvider;
import java.net.URI;
import java.net.http.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PostSummaryIntegrationTest {
    private static final String ARTICLE = PostSummaryEligibilityTest.ARTICLE;
    private static final String SUMMARY = "측정값 누락을 조사하고 대기열을 도입한 실험 기록입니다.";
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired JwtTokenProvider jwt;
    @MockitoBean StudyAssistGateway gateway;
    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private final String name = "ps" + UUID.randomUUID().toString().substring(0,8);
    private long userId;
    private long postId;
    private Long problemId;
    private String token;

    @BeforeEach void setUp() {
        userId = db.queryForObject("INSERT INTO users(username,password,role) VALUES (?,'unused','USER') RETURNING id", Long.class, name);
        token = jwt.generateAccessToken(userId,name,"USER",0);
        postId = createPost(ARTICLE);
        when(gateway.isAvailable()).thenReturn(true);
        when(gateway.summarizePost(anyString(),anyString())).thenReturn(SUMMARY);
    }

    private long createPost(String body) {
        return db.queryForObject("""
                INSERT INTO community_posts(category,title,body,author_id,author_username) VALUES ('HARDWARE','센서 실험',?,?,?) RETURNING id
                """,Long.class,body,userId,name);
    }

    @AfterEach void tearDown() {
        db.update("DELETE FROM study_assist_cache WHERE kind='POST_SUMMARY' AND resource_id IN (SELECT id FROM community_posts WHERE author_id=?)",userId);
        db.update("DELETE FROM community_posts WHERE author_id=?",userId);
        if (problemId != null) db.update("DELETE FROM problems WHERE id=?",problemId);
        db.update("DELETE FROM study_assist_daily_budget WHERE account_id=?",userId);
        db.update("DELETE FROM users WHERE id=?",userId);
    }

    @Test void onlyPermittedRequestsGenerateOncePerRevision() throws Exception {
        assertTrue(eligible(postId));
        assertEquals(401,request(postId,1,false).statusCode());
        var first=request(postId,1,true);
        assertEquals(200,first.statusCode(),first::body);
        assertEquals(SUMMARY,json.readTree(first.body()).path("data").path("summary").asString());
        assertTrue(json.readTree(first.body()).path("data").path("eligible").asBoolean());
        when(gateway.isAvailable()).thenReturn(false);
        assertEquals(200,request(postId,1,true).statusCode());
        verify(gateway).summarizePost("센서 실험",ARTICLE);
        db.update("UPDATE community_posts SET title='센서 실험 수정',version=2 WHERE id=?",postId);
        assertEquals(409,request(postId,1,true).statusCode());
        when(gateway.isAvailable()).thenReturn(true);
        assertEquals(200,request(postId,2,true).statusCode());
        verify(gateway).summarizePost("센서 실험 수정",ARTICLE);
    }

    @Test void aSemanticExclusionIsSharedAcrossRequestsAndExpiresOnEdits() throws Exception {
        when(gateway.summarizePost("센서 실험",ARTICLE)).thenReturn("");
        assertTrue(eligible(postId));
        for (int i=0; i<2; i++) {
            var response=request(postId,1,true);
            assertEquals(200,response.statusCode(),response::body);
            var data=json.readTree(response.body()).path("data");
            assertFalse(data.required("eligible").asBoolean());
            assertEquals("",data.required("summary").asString());
            assertEquals(1,data.required("version").asInt());
            assertFalse(eligible(postId));
        }
        verify(gateway).summarizePost("센서 실험",ARTICLE);
        db.update("UPDATE community_posts SET version=2,body=? WHERE id=?",ARTICLE+" 세부 내용을 보완했습니다.",postId);
        assertTrue(eligible(postId));
    }

    @Test void spamAndCrossPostedCopiesDoNotReachTheGateway() throws Exception {
        long copy=createPost(ARTICLE);
        long spacedCopy=createPost(ARTICLE.replace(" ", "　\n  "));
        long mash=createPost("asdf jkl ㅁㄴㅇㄹ! ".repeat(100));
        for (long id : new long[]{copy,spacedCopy,mash}) {
            assertFalse(eligible(id));
            assertEquals(400,request(id,1,true).statusCode());
        }
        assertTrue(eligible(postId));
        verifyNoInteractions(gateway);
    }

    @Test void cachedSummaryCannotBeReadAfterTheProblemBecomesPrivateOrThePostIsDeleted() throws Exception {
        int number=db.queryForObject("SELECT GREATEST(COALESCE(MAX(problem_number),0),800000)+1 FROM problems",Integer.class);
        problemId=db.queryForObject("""
                INSERT INTO problems(problem_number,problem_title,description,input_description,output_description,rank_type,rank_int,status,visibility,author_id)
                VALUES (?,?,'test','test','test','INITIATE',1,'PUBLISHED','PUBLIC',?) RETURNING id
                """,Long.class,number,"forum-summary-"+name,userId);
        db.update("UPDATE community_posts SET problem_id=? WHERE id=?",problemId,postId);
        assertEquals(200,request(postId,1,true).statusCode());
        db.update("UPDATE problems SET visibility='PRIVATE' WHERE id=?",problemId);
        assertFalse(eligible(postId));
        assertEquals(404,request(postId,1,true).statusCode());
        db.update("UPDATE community_posts SET is_deleted=TRUE,problem_id=NULL WHERE id=?",postId);
        assertEquals(404,request(postId,1,true).statusCode());
        verify(gateway).summarizePost("센서 실험",ARTICLE);
    }

    @Test void editingWhileTheGatewayRunsNeverReturnsThePreviousSummary() throws Exception {
        when(gateway.summarizePost("센서 실험",ARTICLE)).thenAnswer(call -> {
            db.update("UPDATE community_posts SET body='본문을 수정했습니다.',version=2 WHERE id=?",postId);
            return SUMMARY;
        });
        var result=request(postId,1,true);
        assertEquals(409,result.statusCode(),result::body);
        assertFalse(result.body().contains(SUMMARY));
        assertFalse(eligible(postId));
    }

    private boolean eligible(long id) throws Exception {
        var response=request(id,0,false);
        assertEquals(200,response.statusCode(),response::body);
        return json.readTree(response.body()).path("data").required("summaryEligible").asBoolean();
    }

    private HttpResponse<String> request(long id,long version,boolean authenticated) throws Exception {
        var uri=URI.create("http://127.0.0.1:"+port+"/api/community/posts/"+id+(version>0?"/summary":""));
        var request=HttpRequest.newBuilder(uri);
        if (authenticated) request.header("Authorization","Bearer "+token);
        if (version>0) request.header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"version\":"+version+"}"));
        return http.send(request.build(),HttpResponse.BodyHandlers.ofString());
    }
}
