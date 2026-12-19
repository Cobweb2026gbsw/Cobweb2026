package com.drewdrew0414.domain.recommendation;

import com.drewdrew0414.global.openai.StudyAssistGateway;
import com.drewdrew0414.global.security.jwt.JwtTokenProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

/** 실제 HTTP 권한과 PostgreSQL 기록을 거쳐 추천 결과와 학습 대상 선정을 확인합니다. */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"spring.config.import=", "openai.enabled=false", "demo.seed=false"})
class RecommendationIntegrationTest {
    // 추천은 이 게이트웨이를 쓰지 않습니다. ProblemHint·StudyAssistCache 테스트와 같은 설정을 선언해 컨텍스트를
    // 재사용합니다. 설정이 다른 컨텍스트가 하나 늘 때마다 연결 풀이 열려, 기본 max_connections(100)를 넘기기 쉽습니다.
    @MockitoBean StudyAssistGateway gateway;
    @Autowired JdbcTemplate db;
    @Autowired JwtTokenProvider jwt;
    @Autowired ObjectMapper json;
    @Autowired RecommendationService service;
    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private final String suffix = UUID.randomUUID().toString().substring(0, 6);
    private final List<Long> users = new ArrayList<>();
    private long author;
    private int nextNumber;

    @BeforeEach void setUp() {
        author = createUser("a");
        nextNumber = db.queryForObject("SELECT GREATEST(COALESCE(MAX(problem_number),0),820000)+1 FROM problems", Integer.class);
        service.invalidate();
    }

    @AfterEach void cleanUp() {
        service.invalidate();
        db.update("DELETE FROM group_contests WHERE created_by=?", author);
        db.update("DELETE FROM problems WHERE author_id=?", author);
        for (long id : users) db.update("DELETE FROM users WHERE id=?", id);
    }

    @Test void requiresLoginAndRejectsOutOfRangeLimits() throws Exception {
        long user = createUser("u");
        assertEquals(401, get("", null).statusCode());
        assertEquals(200, get("", token(user)).statusCode());
        assertEquals(400, get("?limit=0", token(user)).statusCode());
        assertEquals(400, get("?limit=51", token(user)).statusCode());
        assertEquals(400, get("?limit=abc", token(user)).statusCode());
        assertEquals(200, get("?limit=50", token(user)).statusCode());
    }

    @Test void recommendsOnlyUnsolvedPracticeProblemsOrderedByDistanceFromTheTarget() throws Exception {
        long user = createUser("u");
        long group = db.queryForObject("SELECT id FROM study_groups WHERE system_key='COBWEB_DEFAULT'", Long.class);

        var easy = problem("INITIATE", 5, "PUBLISHED", "PUBLIC", null, "구현");
        var mid = problem("ELITE", 3, "PUBLISHED", "PUBLIC", null, "정렬");
        var hard = problem("ABSOLUTE", 1, "PUBLISHED", "PUBLIC", null);
        var tried = problem("SKILLED", 5, "PUBLISHED", "PUBLIC", null);
        var solved = problem("INITIATE", 4, "PUBLISHED", "PUBLIC", null);
        var hiddenPrivate = problem("INITIATE", 3, "PUBLISHED", "PRIVATE", null);
        var hiddenGroup = problem("INITIATE", 2, "PUBLISHED", "GROUP", group);
        var hiddenDraft = problem("INITIATE", 1, "DRAFT", "PUBLIC", null);
        var inContest = problem("SKILLED", 4, "PUBLISHED", "GROUP", group);
        long contest = db.queryForObject("""
            INSERT INTO group_contests(group_id,title,starts_at,ends_at,created_by)
            VALUES (?,'추천 격리 검증',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + INTERVAL '1 hour',?) RETURNING id
            """, Long.class, group, author);
        db.update("INSERT INTO contest_problems(contest_id,problem_id,display_order) VALUES (?,?,1)", contest, inContest.id());
        db.update("UPDATE problems SET visibility='PUBLIC',group_id=NULL WHERE id=?", inContest.id());

        db.update("INSERT INTO user_solved_problems(user_id,problem_id,awarded_points) VALUES (?,?,10)", user, solved.id());
        // 풀지 못한 채 도전만 한 문제는 계속 추천 후보입니다.
        submit(user, tried.id(), "WRONG_ANSWER", LocalDateTime.of(2026, 3, 1, 0, 0));
        // 대회 제출과 채점되지 않은 결과는 사용자의 풀이 이력으로 보지 않습니다.
        service.invalidate();

        // 공유 DB에 다른 공개 문제가 몇 개 있든 한도에 잘리지 않도록 전체 후보는 서비스에서 확인하고,
        // HTTP는 응답 규약과 그 순위의 앞부분 일관성을 확인합니다.
        var all = service.rankAll(user);
        Set<Integer> numbers = new HashSet<>();
        all.forEach(item -> numbers.add(item.number()));
        for (var included : List.of(easy, mid, hard, tried)) assertTrue(numbers.contains(included.number()), "missing " + included.number());
        for (var excluded : List.of(solved, hiddenPrivate, hiddenGroup, hiddenDraft, inContest))
            assertFalse(numbers.contains(excluded.number()), "must not recommend " + excluded.number());
        for (var item : all) if (item.number() == easy.number()) assertEquals(List.of("구현"), item.tags());

        var body = ok(get("?limit=50", token(user)));
        var items = body.path("items");
        assertEquals(Math.min(50, all.size()), items.size());
        for (int i = 0; i < items.size(); i++) assertEquals(all.get(i).number(), items.get(i).path("number").asInt());
        for (JsonNode item : items) for (var excluded : List.of(solved, hiddenPrivate, hiddenGroup, hiddenDraft, inContest))
            assertNotEquals(excluded.number(), item.path("number").asInt());

        double previousDistance = -1;
        for (JsonNode item : items) {
            double probability = item.path("solveProbability").asDouble();
            assertTrue(probability > 0 && probability < 1, "probability " + probability);
            assertEquals(probability, Math.round(probability * 1000) / 1000.0, 0);
            double distance = Math.abs(probability - RecommendationService.TARGET_PROBABILITY);
            assertTrue(distance >= previousDistance - 1e-9, "items must be ordered by distance from the target");
            previousDistance = distance;
        }
        JsonNode first = items.get(0);
        assertTrue(first.path("rankType").asString().length() > 0);
        assertTrue(first.path("rankInt").asInt() >= 1 && first.path("rankInt").asInt() <= 5);
        assertTrue(first.path("tags").isArray());

        var model = body.path("model");
        assertTrue(Set.of("TRAINED", "PRIOR").contains(model.path("source").asString()));
        assertNotNull(Instant.parse(model.path("trainedAt").asString()));
        assertTrue(model.path("trainingSamples").asInt() >= 0);

        // limit은 같은 순서의 앞부분을 돌려줍니다.
        var limited = ok(get("?limit=2", token(user))).path("items");
        assertEquals(2, limited.size());
        assertEquals(items.get(0).path("number").asInt(), limited.get(0).path("number").asInt());
        assertEquals(items.get(1).path("number").asInt(), limited.get(1).path("number").asInt());
    }

    @Test void learnsFromFirstSubmissionsOnlyAndRanksAFreshUsersProblemsByDifficulty() throws Exception {
        String[][] ladder = {{"INITIATE", "5"}, {"INITIATE", "3"}, {"SKILLED", "5"}, {"SKILLED", "3"},
            {"ELITE", "5"}, {"ELITE", "3"}, {"EXPERT", "5"}, {"EXPERT", "3"}};
        var problems = new ArrayList<Made>();
        for (String[] rank : ladder) problems.add(problem(rank[0], Integer.parseInt(rank[1]), "PUBLISHED", "PUBLIC", null));

        // 앞의 4문제는 모두 첫 제출에 통과하고, 5·6번은 일부만, 7·8번은 아무도 첫 제출에 통과하지 못합니다.
        // 실패한 사람도 나중에 다시 제출해 통과하므로 "결국 풀었는가"로 라벨을 만들면 모두 성공이 되어 학습이 불가능해집니다.
        LocalDateTime base = LocalDateTime.of(2026, 3, 1, 0, 0);
        int expectedSamples = 0;
        for (int i = 0; i < 16; i++) {
            long learner = createUser("l");
            for (int j = 0; j < problems.size(); j++) {
                boolean firstPass = j < 4 || (j < 6 && i % 4 == 0);
                LocalDateTime first = base.plusHours(i).plusMinutes(j * 10L);
                submit(learner, problems.get(j).id(), firstPass ? "ACCEPTED" : "WRONG_ANSWER", first);
                LocalDateTime solvedAt = firstPass ? first.plusSeconds(1) : first.plusMinutes(5);
                if (!firstPass) submit(learner, problems.get(j).id(), "ACCEPTED", solvedAt);
                db.update("INSERT INTO user_solved_problems(user_id,problem_id,solved_at,awarded_points) VALUES (?,?,?,10)",
                    learner, problems.get(j).id(), solvedAt);
                expectedSamples++;
            }
        }
        long fresh = createUser("f");
        service.invalidate();

        var model = ok(get("?limit=1", token(fresh))).path("model");
        assertEquals("TRAINED", model.path("source").asString());
        assertTrue(model.path("trainingSamples").asInt() >= expectedSamples, "samples=" + model.path("trainingSamples"));

        Map<Integer, Double> probability = new HashMap<>();
        service.rankAll(fresh).forEach(item -> probability.put(item.number(), item.solveProbability()));
        for (Made problem : problems) assertTrue(probability.containsKey(problem.number()), "fresh user should see " + problem.number());
        double easiest = probability.get(problems.getFirst().number());
        double hardest = probability.get(problems.getLast().number());
        assertTrue(easiest > hardest + 0.2, "easiest=" + easiest + " hardest=" + hardest);
        assertTrue(probability.get(problems.get(1).number()) > probability.get(problems.get(6).number()));
    }

    private record Made(long id, int number) {}

    private Made problem(String rank, int level, String status, String visibility, Long group, String... tags) {
        int number = nextNumber++;
        long id = db.queryForObject("""
            INSERT INTO problems(problem_number,problem_title,rank_type,rank_int,description,input_description,
                output_description,status,visibility,group_id,author_id)
            VALUES (?,?,?,?,'설명','입력','출력',?,?,?,?) RETURNING id
            """, Long.class, number, "추천 " + suffix + number, rank, level, status, visibility, group, author);
        for (String tag : tags) {
            db.update("INSERT INTO tags(name) VALUES (?) ON CONFLICT DO NOTHING", tag);
            db.update("INSERT INTO problem_tags(problem_id,tag_id) SELECT ?,id FROM tags WHERE lower(name)=lower(?)", id, tag);
        }
        return new Made(id, number);
    }

    private void submit(long user, long problem, String status, LocalDateTime at) {
        db.update("""
            INSERT INTO submissions(user_id,problem_id,language,source_code,status,submitted_at)
            VALUES (?,?,'PYTHON','print(1)',?,?)
            """, user, problem, status, at);
    }

    private long createUser(String prefix) {
        String name = prefix + suffix + users.size();
        long id = db.queryForObject("INSERT INTO users(username,password) VALUES(?,'unused') RETURNING id", Long.class, name);
        users.add(id);
        return id;
    }

    private String token(long user) {
        return jwt.generateAccessToken(user, db.queryForObject("SELECT username FROM users WHERE id=?", String.class, user), "USER", 0);
    }

    private HttpResponse<String> get(String query, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/recommendations/problems" + query));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode ok(HttpResponse<String> response) throws Exception {
        assertEquals(200, response.statusCode(), response.body());
        var envelope = json.readTree(response.body());
        assertTrue(envelope.path("success").asBoolean(), response.body());
        return envelope.path("data");
    }
}
