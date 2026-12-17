package com.drewdrew0414.global.openai;

import com.drewdrew0414.global.exception.ApiException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static com.drewdrew0414.global.openai.StudyAssistCache.Kind.POST_SUMMARY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.import=", "openai.enabled=false", "demo.seed=false"})
class StudyAssistCacheIntegrationTest {
    @Autowired StudyAssistCache cache;
    @Autowired JdbcTemplate db;
    @MockitoBean StudyAssistGateway gateway;
    private final long id = UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    private final String hash = StudyAssistCache.fingerprint("문서", "본문");

    @AfterEach void clean() {
        db.update("DELETE FROM study_assist_cache WHERE kind='POST_SUMMARY' AND resource_id=?", id);
        db.update("DELETE FROM study_assist_daily_budget WHERE account_id=?", id);
    }

    @Test void concurrentReadersShareOnePaidAttemptAndFinishedResultSurvivesDisable() throws Exception {
        when(gateway.isAvailable()).thenReturn(true);
        var running = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> cache.getOrGenerate(POST_SUMMARY, id, hash, id, () -> {
                running.countDown();
                try { assertTrue(release.await(15, TimeUnit.SECONDS)); }
                catch (InterruptedException ex) { throw new AssertionError(ex); }
                return List.of("공유 요약");
            }));
            try {
                assertTrue(running.await(10, TimeUnit.SECONDS));
                assertEquals(429, assertThrows(ApiException.class, () -> cache.getOrGenerate(
                        POST_SUMMARY, id, hash, id, () -> fail("중복 생성"))).getStatusCode().value());
            } finally { release.countDown(); }
            assertEquals(List.of("공유 요약"), first.get(10, TimeUnit.SECONDS));
        }
        when(gateway.isAvailable()).thenReturn(false);
        assertEquals(List.of("공유 요약"), cache.getOrGenerate(POST_SUMMARY, id, hash, id, () -> fail("캐시 무시")));
        assertEquals(1, db.queryForObject("SELECT attempts FROM study_assist_daily_budget WHERE account_id=?", Integer.class, id));
    }

    @Test void exhaustedDailyQuotaRollsBackTheClaimAndLeavesTheProviderUntouched() {
        when(gateway.isAvailable()).thenReturn(true);
        db.update("INSERT INTO study_assist_daily_budget VALUES ((now() AT TIME ZONE 'Asia/Seoul')::date,?,10)", id);
        assertEquals(429, assertThrows(ApiException.class, () -> cache.getOrGenerate(
                POST_SUMMARY, id, hash, id, () -> fail("한도 초과 호출"))).getStatusCode().value());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM study_assist_cache WHERE resource_id=?", Integer.class, id));
    }
}
