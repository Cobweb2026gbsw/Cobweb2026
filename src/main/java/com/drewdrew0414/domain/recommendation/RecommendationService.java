package com.drewdrew0414.domain.recommendation;

import com.drewdrew0414.domain.problem.ProblemService;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Attempt;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Problem;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Solve;
import com.drewdrew0414.global.exception.ApiException;
import com.drewdrew0414.global.security.CustomUserDetails;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;

/**
 * 로지스틱 회귀로 "이 문제를 첫 제출에서 맞힐 확률"을 예측해 다음에 풀 문제를 추천합니다.
 *
 * <p>모델은 전체 사용자의 첫 제출 기록으로 학습해 메모리에 잠시 보관하고, 요청마다 해당 사용자의
 * 기록으로 특징을 계산합니다. 기록이 부족하면 사전 가중치로 동작하며 응답의 {@code model.source}가
 * {@code PRIOR}로 표시됩니다. 외부 서비스나 새 테이블은 사용하지 않습니다.
 */
@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class RecommendationService {
    private static final Logger log = LoggerFactory.getLogger(RecommendationService.class);

    static final int DEFAULT_LIMIT = 10;
    static final int MAX_LIMIT = 50;
    /** 너무 쉽지도 어렵지도 않게, 첫 제출 성공 확률이 이 값에 가까운 문제를 먼저 추천합니다. */
    static final double TARGET_PROBABILITY = 0.65;
    private static final long MODEL_TTL_NANOS = TimeUnit.MINUTES.toNanos(15);
    private static final long RETRY_NANOS = TimeUnit.MINUTES.toNanos(1);

    // 일반 풀이 화면의 공개 연습 문제만 대상으로 합니다. 힌트 기능과 같은 기준입니다.
    private static final String PRACTICE = """
        p.status='PUBLISHED' AND p.visibility='PUBLIC' AND p.group_id IS NULL
        AND NOT EXISTS (SELECT 1 FROM contest_problems cp WHERE cp.problem_id=p.id)
        """;
    private static final String CATALOG_SQL = """
        SELECT p.id,p.problem_number,p.problem_title,p.rank_type,p.rank_int,
               COALESCE((SELECT array_agg(t.name ORDER BY t.name)
                           FROM problem_tags pt JOIN tags t ON t.id=pt.tag_id
                          WHERE pt.problem_id=p.id),ARRAY[]::varchar[]) AS tags
          FROM problems p
         WHERE\s""" + PRACTICE;
    // 대회 제출은 제외하고, 시스템 오류 등 채점되지 않은 결과는 건너뛴 첫 판정만 씁니다.
    private static final String ATTEMPT_SQL = """
        SELECT DISTINCT ON (s.user_id,s.problem_id) s.user_id,s.problem_id,s.submitted_at,(s.status='ACCEPTED') AS passed
          FROM submissions s JOIN problems p ON p.id=s.problem_id
         WHERE s.contest_id IS NULL
           AND s.status IN ('ACCEPTED','WRONG_ANSWER','TIME_LIMIT_EXCEEDED','MEMORY_LIMIT_EXCEEDED','RUNTIME_ERROR','COMPILATION_ERROR')
           AND\s""" + PRACTICE;
    private static final String SOLVE_SQL = """
        SELECT u.user_id,u.problem_id,u.solved_at
          FROM user_solved_problems u JOIN problems p ON p.id=u.problem_id
         WHERE\s""" + PRACTICE;

    private final JdbcTemplate db;
    private volatile CachedModel cached;

    public RecommendationService(JdbcTemplate db) {
        this.db = db;
    }

    public record Recommendations(ModelInfo model, List<Item> items) {}

    /** @param source TRAINED(실제 기록으로 학습) 또는 PRIOR(기록 부족으로 기본 규칙 사용) */
    public record ModelInfo(String source, int trainingSamples, String trainedAt) {}

    /** @param solveProbability 첫 제출에서 맞힐 것으로 예측한 확률(0~1) */
    public record Item(int number, String title, String rankType, int rankInt, List<String> tags,
                       double solveProbability) {}

    private record CachedModel(RecommendationModel model, long expiresAtNanos) {}

    public Recommendations recommend(int limit, CustomUserDetails user) {
        long userId = ProblemService.requireUser(user);
        if (limit < 1 || limit > MAX_LIMIT)
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit은 1 이상 " + MAX_LIMIT + " 이하여야 합니다.");
        var model = model();
        var ranked = rank(userId, model);
        return new Recommendations(new ModelInfo(model.source(), model.samples(), model.trainedAt().toString()),
            ranked.stream().limit(limit).toList());
    }

    /** 한도 없이 목표 확률에 가까운 순서로 정렬한 전체 후보입니다. 테스트가 후보 전체를 확인할 때 씁니다. */
    List<Item> rankAll(long userId) {
        return rank(userId, model());
    }

    private List<Item> rank(long userId, RecommendationModel model) {
        var catalog = catalog();
        var attempts = attempts(userId).getOrDefault(userId, List.of());
        var solves = solves(userId).getOrDefault(userId, List.of());
        var state = RecommendationFeatures.stateOf(catalog, attempts, solves);
        var solved = new HashSet<Long>();
        for (Solve solve : solves) solved.add(solve.problemId());

        var items = new ArrayList<Scored>();
        for (Problem problem : catalog.values())
            if (!solved.contains(problem.id())) items.add(new Scored(problem, model.probability(state, problem)));
        items.sort(Comparator.comparingDouble((Scored scored) -> Math.abs(scored.probability() - TARGET_PROBABILITY))
            .thenComparingInt(scored -> scored.problem().number()));
        return items.stream().map(scored -> new Item(scored.problem().number(),
            scored.problem().title(), scored.problem().rankType(), scored.problem().rankInt(),
            scored.problem().tags(), Math.round(scored.probability() * 1000) / 1000.0)).toList();
    }

    private record Scored(Problem problem, double probability) {}

    /** 다음 요청에서 모델을 다시 학습하게 합니다. */
    void invalidate() {
        cached = null;
    }

    private RecommendationModel model() {
        CachedModel current = cached;
        if (current != null && System.nanoTime() - current.expiresAtNanos() < 0) return current.model();
        synchronized (this) {
            current = cached;
            if (current != null && System.nanoTime() - current.expiresAtNanos() < 0) return current.model();
            try {
                var trained = train();
                cached = new CachedModel(trained, System.nanoTime() + MODEL_TTL_NANOS);
                return trained;
            } catch (RuntimeException failure) {
                // 학습 실패가 추천 전체를 막지 않도록 이전 모델(없으면 기본 규칙)로 잠시 버팁니다.
                log.warn("Recommendation model training failed; using fallback", failure);
                var fallback = current != null ? current.model() : RecommendationModel.prior(Instant.now());
                cached = new CachedModel(fallback, System.nanoTime() + RETRY_NANOS);
                return fallback;
            }
        }
    }

    private RecommendationModel train() {
        return RecommendationModel.train(catalog(), attempts(null), solves(null), Instant.now());
    }

    private Map<Long, Problem> catalog() {
        var result = new LinkedHashMap<Long, Problem>();
        db.query(CATALOG_SQL + " ORDER BY p.problem_number", rs -> {
            String[] tags = (String[]) rs.getArray("tags").getArray();
            var problem = Problem.of(rs.getLong("id"), rs.getInt("problem_number"), rs.getString("problem_title"),
                rs.getString("rank_type"), rs.getInt("rank_int"), List.of(tags));
            result.put(problem.id(), problem);
        });
        return result;
    }

    /** {@code userId}가 null이면 모든 사용자의 기록입니다. */
    private Map<Long, List<Attempt>> attempts(Long userId) {
        var result = new LinkedHashMap<Long, List<Attempt>>();
        String sql = ATTEMPT_SQL + (userId == null ? "" : " AND s.user_id=?")
            + " ORDER BY s.user_id,s.problem_id,s.submitted_at,s.id";
        RowCallbackHandler handler = rs -> result.computeIfAbsent(rs.getLong("user_id"), key -> new ArrayList<>())
            .add(new Attempt(rs.getLong("problem_id"), rs.getObject("submitted_at", LocalDateTime.class),
                rs.getBoolean("passed")));
        query(sql, userId, handler);
        return result;
    }

    private Map<Long, List<Solve>> solves(Long userId) {
        var result = new LinkedHashMap<Long, List<Solve>>();
        String sql = SOLVE_SQL + (userId == null ? "" : " AND u.user_id=?");
        RowCallbackHandler handler = rs -> result.computeIfAbsent(rs.getLong("user_id"), key -> new ArrayList<>())
            .add(new Solve(rs.getLong("problem_id"), rs.getObject("solved_at", LocalDateTime.class)));
        query(sql, userId, handler);
        return result;
    }

    private void query(String sql, Long userId, RowCallbackHandler handler) {
        if (userId == null) db.query(sql, handler);
        else db.query(sql, handler, userId);
    }
}
