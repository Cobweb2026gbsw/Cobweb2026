package com.drewdrew0414.domain.problem;

import com.drewdrew0414.global.openai.StudyAssistGateway;
import com.drewdrew0414.global.security.jwt.JwtTokenProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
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
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 실제 HTTP 권한과 PostgreSQL 캐시를 거치되 외부 모델 호출만 대체합니다. */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"spring.config.import=", "openai.enabled=false", "demo.seed=false"})
class ProblemHintIntegrationTest {
    private static final List<String> HINTS = List.of("두 수의 예시를 적어 보세요.",
        "어느 값을 먼저 비교할지 생각해 보세요.", "두 값이 같을 때도 점검해 보세요.");
    @MockitoBean StudyAssistGateway gateway;
    @Autowired JdbcTemplate db;
    @Autowired JwtTokenProvider jwt;
    @Autowired ObjectMapper json;
    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private final String name = "h" + UUID.randomUUID().toString().substring(0, 8);
    private long userId, problemId;
    private int number;
    private String token;

    @BeforeEach void setUp() {
        userId = db.queryForObject("INSERT INTO users(username,password) VALUES(?,'unused') RETURNING id", Long.class, name);
        token = jwt.generateAccessToken(userId, name, "USER", 0);
        number = db.queryForObject("SELECT GREATEST(COALESCE(MAX(problem_number),0),810000)+1 FROM problems", Integer.class);
        problemId = db.queryForObject("""
            INSERT INTO problems(problem_number,problem_title,description,input_description,output_description,
                constraints_text,status,visibility,author_id)
            VALUES (?,?,'두 정수 중 큰 값을 구하세요.','정수 두 개','큰 값','절댓값 100 이하','PUBLISHED','PUBLIC',?)
            RETURNING id
            """, Long.class, number, "비교 " + name, userId);
        when(gateway.isAvailable()).thenReturn(true);
        when(gateway.generateHints(anyString(), anyString(), anyString())).thenReturn(HINTS);
    }

    @AfterEach void cleanUp() {
        db.update("DELETE FROM study_assist_cache WHERE kind='PROBLEM_HINTS' AND resource_id=?", problemId);
        db.update("DELETE FROM study_assist_daily_budget WHERE account_id=?", userId);
        db.update("DELETE FROM group_contests WHERE created_by=?", userId);
        db.update("DELETE FROM problems WHERE id=?", problemId);
        db.update("DELETE FROM users WHERE id=?", userId);
    }

    @Test void publicHintsAreGeneratedOnlyFromPublicDataAndReusedUntilTheTaskChanges() throws Exception {
        db.update("INSERT INTO reference_solutions(problem_id,language,file_name,source_code) VALUES (?,'PYTHON','private.py','never-send-source')", problemId);
        db.update("INSERT INTO problem_test_cases(problem_id,input_data,expected_output) VALUES (?,'never-send-input','never-send-output')", problemId);
        assertTrue(json.readTree(request(false, false).body()).path("data").path("hintsAvailable").asBoolean());
        assertEquals(401, request(true, false).statusCode());
        var response = request(true, true);
        assertEquals(200, response.statusCode(), response.body());
        assertEquals(HINTS, json.readTree(response.body()).path("data").path("hints").valueStream().map(node -> node.asString()).toList());
        when(gateway.isAvailable()).thenReturn(false);
        assertEquals(200, request(true, true).statusCode());
        verify(gateway).generateHints(eq("비교 " + name), argThat(statement ->
            statement.contains("두 정수 중 큰 값을 구하세요.") && statement.contains("정수 두 개")
            && statement.contains("큰 값") && !statement.contains("never-send")), contains("절댓값 100 이하"));
        db.update("UPDATE problems SET rank_type='SKILLED' WHERE id=?", problemId);
        when(gateway.isAvailable()).thenReturn(true);
        assertEquals(200, request(true, true).statusCode());
        verify(gateway).generateHints(anyString(), contains("SKILLED"), anyString());
    }

    @Test void ownerCannotReadCachedHintsAfterWithdrawalOrContestAssignment() throws Exception {
        assertEquals(200, request(true, true).statusCode());
        db.update("UPDATE problems SET visibility='PRIVATE' WHERE id=?", problemId);
        assertFalse(json.readTree(request(false, true).body()).path("data").path("hintsAvailable").asBoolean());
        assertEquals(404, request(true, true).statusCode());
        long group = db.queryForObject("SELECT id FROM study_groups WHERE system_key='COBWEB_DEFAULT'", Long.class);
        db.update("UPDATE problems SET visibility='GROUP',group_id=? WHERE id=?", group, problemId);
        assertEquals(404, request(true, true).statusCode());
        long contest = db.queryForObject("""
            INSERT INTO group_contests(group_id,title,starts_at,ends_at,created_by)
            VALUES (?,'힌트 격리 검증',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + INTERVAL '1 hour',?) RETURNING id
            """, Long.class, group, userId);
        db.update("INSERT INTO contest_problems(contest_id,problem_id,display_order) VALUES (?,?,1)", contest, problemId);
        // 이전 데이터에 잘못된 시험 연결이 남아도 공개 문제 힌트 경로로 접근할 수 없습니다.
        db.update("UPDATE problems SET visibility='PUBLIC',group_id=NULL WHERE id=?", problemId);
        assertFalse(json.readTree(request(false, true).body()).path("data").path("hintsAvailable").asBoolean());
        assertEquals(404, request(true, true).statusCode());
        verify(gateway, times(1)).generateHints(anyString(), anyString(), anyString());
    }

    @Test void aProblemEditedWhileGeneratingNeverReturnsOldHints() throws Exception {
        when(gateway.generateHints(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            db.update("UPDATE problems SET description='다른 문제 설명' WHERE id=?", problemId);
            return HINTS;
        });
        var response = request(true, true);
        assertEquals(409, response.statusCode(), response.body());
        assertFalse(response.body().contains(HINTS.getFirst()));
    }

    @Test void aLongStatementKeepsItsEndAndBothIoSectionsWithinThePromptBudget() throws Exception {
        String description = "설명 시작" + "🧩".repeat(6100) + "설명 끝";
        db.update("UPDATE problems SET description=? WHERE id=?", description, problemId);
        assertEquals(200, request(true, true).statusCode());
        verify(gateway).generateHints(anyString(), argThat(statement ->
            statement.contains("설명 시작") && statement.contains("설명 끝") && statement.contains("(중간 생략)")
            && statement.contains("입력: 정수 두 개") && statement.contains("출력: 큰 값")
            && statement.codePointCount(0, statement.length()) < 6150
            && statement.codePoints().noneMatch(cp -> cp >= 0xD800 && cp <= 0xDFFF)), anyString());
    }

    private HttpResponse<String> request(boolean hints, boolean authenticated) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/problems/" + number
            + (hints ? "/hints" : "")));
        if (authenticated) request.header("Authorization", "Bearer " + token);
        if (hints) request.POST(HttpRequest.BodyPublishers.noBody());
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
