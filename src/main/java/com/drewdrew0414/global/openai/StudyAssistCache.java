package com.drewdrew0414.global.openai;

import com.drewdrew0414.global.exception.ApiException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 내용이 바뀌면 다시 생성합니다. 호출자는 캐시를 읽더라도 공개 범위와 열람 권한을 확인해야 합니다. */
@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class StudyAssistCache {
    public enum Kind { POST_SUMMARY, PROBLEM_HINTS }

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final JdbcTemplate db;
    private final TransactionTemplate claims;
    private final ObjectMapper json;
    private final StudyAssistGateway gateway;

    public StudyAssistCache(JdbcTemplate db, PlatformTransactionManager manager, ObjectMapper json, StudyAssistGateway gateway) {
        this.db = db;
        this.claims = new TransactionTemplate(manager);
        this.claims.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.json = json;
        this.gateway = gateway;
    }

    public static String fingerprint(String... fields) {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                hash.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                hash.update(bytes);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    public List<String> getOrGenerate(Kind kind, long resourceId, String fingerprint, long userId,
                                      Supplier<List<String>> generator) {
        if (userId <= 0) throw new ApiException(HttpStatus.UNAUTHORIZED);
        UUID token = UUID.randomUUID();
        List<String> stored = claims.execute(tx -> {
            List<String> cached = read(kind, resourceId, fingerprint);
            if (cached != null) return cached;
            if (!gateway.isAvailable()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE);
            int claimed = db.update("""
                    INSERT INTO study_assist_cache(kind,resource_id,content_hash,claim_token,retry_after)
                    VALUES (?,?,?,?,now()+interval '2 minutes')
                    ON CONFLICT (kind,resource_id) DO UPDATE SET content_hash=EXCLUDED.content_hash,
                        result=NULL,claim_token=EXCLUDED.claim_token,retry_after=EXCLUDED.retry_after
                    WHERE (study_assist_cache.result IS NULL OR study_assist_cache.content_hash<>EXCLUDED.content_hash)
                      AND (study_assist_cache.retry_after IS NULL OR study_assist_cache.retry_after<=now())
                    """, kind.name(), resourceId, fingerprint, token);
            if (claimed == 0) {
                // 다른 요청이 방금 저장을 마쳤을 수 있습니다.
                var ready = read(kind, resourceId, fingerprint);
                if (ready != null) return ready;
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS);
            }
            LocalDate today = LocalDate.now(SEOUL);
            charge(today, 0, 100);
            charge(today, userId, 10);
            return null;
        });
        if (stored != null) return stored;

        // 외부 응답을 기다리는 동안 DB 연결과 행 잠금을 보유하지 않습니다.
        List<String> result;
        try {
            result = List.copyOf(Objects.requireNonNull(generator.get()));
        } catch (RuntimeException failure) {
            db.update("""
                    UPDATE study_assist_cache SET claim_token=NULL,retry_after=now()+interval '15 seconds'
                    WHERE kind=? AND resource_id=? AND claim_token=?
                    """, kind.name(), resourceId, token);
            if (failure instanceof ApiException accessChanged) throw accessChanged;
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        int saved = db.update("""
                UPDATE study_assist_cache SET result=CAST(? AS jsonb),claim_token=NULL,retry_after=NULL
                WHERE kind=? AND resource_id=? AND claim_token=?
                """, json.writeValueAsString(result), kind.name(), resourceId, token);
        if (saved == 0) throw new ApiException(HttpStatus.CONFLICT);
        return result;
    }

    private List<String> read(Kind kind, long id, String hash) {
        var rows = db.queryForList("""
                SELECT result::text FROM study_assist_cache
                WHERE kind=? AND resource_id=? AND content_hash=? AND result IS NOT NULL
                """, String.class, kind.name(), id, hash);
        return rows.isEmpty() ? null : List.of(json.readValue(rows.getFirst(), String[].class));
    }

    private void charge(LocalDate day, long account, int limit) {
        int changed = db.update("""
                INSERT INTO study_assist_daily_budget(usage_date,account_id,attempts) VALUES (?,?,1)
                ON CONFLICT (usage_date,account_id) DO UPDATE SET attempts=study_assist_daily_budget.attempts+1
                WHERE study_assist_daily_budget.attempts<?
                """, day, account, limit);
        if (changed == 0) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS);
    }
}
