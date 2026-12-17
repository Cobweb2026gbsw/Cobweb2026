package com.drewdrew0414.domain.problem;

import com.drewdrew0414.global.exception.ApiException;
import com.drewdrew0414.global.openai.StudyAssistCache;
import com.drewdrew0414.global.openai.StudyAssistGateway;
import com.drewdrew0414.global.security.CustomUserDetails;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 일반 풀이 화면에 공개된 설명만 사용해 단계별 힌트를 한 번에 생성합니다. */
@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ProblemHintService {
    private final JdbcTemplate db;
    private final StudyAssistCache cache;
    private final StudyAssistGateway gateway;

    public ProblemHintService(JdbcTemplate db, StudyAssistCache cache, StudyAssistGateway gateway) {
        this.db = db;
        this.cache = cache;
        this.gateway = gateway;
    }

    public record Hints(List<String> hints) {}

    public Hints hints(int number, CustomUserDetails user) {
        long userId = ProblemService.requireUser(user);
        var source = publicSource(number);
        var hints = cache.getOrGenerate(StudyAssistCache.Kind.PROBLEM_HINTS, source.id(), source.fingerprint(), userId, () -> {
            ensureCurrent(number, source);
            return gateway.generateHints(source.title(), source.statement(), source.limits());
        });
        ensureCurrent(number, source);
        return new Hints(hints);
    }

    // 예약을 기다리거나 외부 응답이 오는 동안 편집·보관·시험 편입이 발생할 수 있습니다.
    private void ensureCurrent(int number, HintSource source) {
        if (!source.equals(publicSource(number)))
            throw new ApiException(HttpStatus.CONFLICT, "문제가 수정됐습니다. 새로고침 후 힌트를 다시 열어주세요.");
    }

    private HintSource publicSource(int number) {
        var rows = db.query("""
            SELECT p.id,p.problem_title,p.description,p.input_description,p.output_description,
                   COALESCE(p.constraints_text,'') AS constraints_text,p.rank_type,p.rank_int,p.time_limit_ms,p.memory_limit_mb,
                   COALESCE((SELECT string_agg(t.name, ', ' ORDER BY t.name)
                               FROM problem_tags pt JOIN tags t ON t.id=pt.tag_id
                              WHERE pt.problem_id=p.id),'') AS tags
              FROM problems p
             WHERE p.problem_number=? AND p.status='PUBLISHED' AND p.visibility='PUBLIC' AND p.group_id IS NULL
               AND NOT EXISTS (SELECT 1 FROM contest_problems cp WHERE cp.problem_id=p.id)
            """, (row, index) -> new HintSource(row.getLong("id"), row.getString("problem_title"),
                row.getString("description"), row.getString("input_description"), row.getString("output_description"),
                row.getString("constraints_text"), row.getString("rank_type"), row.getInt("rank_int"),
                row.getInt("time_limit_ms"), row.getInt("memory_limit_mb"),
                row.getString("tags")), number);
        if (rows.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND);
        return rows.getFirst();
    }

    private record HintSource(long id, String title, String description, String input, String output,
                              String constraints, String rankType, int rank, int timeLimitMs, int memoryLimitMb, String tags) {
        String statement() {
            return "난이도: " + rankType + " " + rank + "\n태그: " + tags + "\n문제 설명: " + excerpt(description, 6000)
                + "\n입력: " + excerpt(input, 1000) + "\n출력: " + excerpt(output, 1000);
        }

        String limits() {
            return "시간 제한: " + timeLimitMs + " ms, 메모리 제한: " + memoryLimitMb + " MiB\n" + excerpt(constraints, 2000);
        }

        String fingerprint() {
            return StudyAssistCache.fingerprint(title, description, input, output, constraints, rankType,
                Integer.toString(rank), Integer.toString(timeLimitMs), Integer.toString(memoryLimitMb), tags);
        }
    }

    /** 큰 문제도 설명의 앞뒤와 별도 입출력 규격을 함께 전달하고 전체 원문은 버전 비교에만 사용합니다. */
    private static String excerpt(String text, int limit) {
        if (text.length() <= limit || text.codePointCount(0, text.length()) <= limit) return text;
        int headEnd = text.offsetByCodePoints(0, limit / 2);
        int tailStart = text.offsetByCodePoints(text.length(), -limit / 2);
        return text.substring(0, headEnd) + "\n(중간 생략)\n" + text.substring(tailStart);
    }
}
