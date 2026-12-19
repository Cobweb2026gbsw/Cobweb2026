package com.drewdrew0414.domain.recommendation;

import com.drewdrew0414.domain.learningreport.LearningReportScores;
import com.drewdrew0414.domain.user.entity.RankType;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * (사용자, 문제) 한 쌍을 로지스틱 회귀의 입력 벡터로 바꿉니다.
 *
 * <p>예측 대상은 "이 사용자가 이 문제를 첫 제출에서 맞힐 확률"입니다. 학습 표본을 만들 때는 각 첫 제출
 * <b>이전</b>의 기록만 사용자 특징에 반영하므로, 결과가 특징으로 새어 들어가지 않습니다.
 */
final class RecommendationFeatures {
    /** 편향, 문제 난이도, 실력 대비 난이도, 내 정답률, 주제 숙련도, 문제 정답률, 경험량 */
    static final int SIZE = 7;
    /** DB의 cobweb_rank_step과 같은 값입니다. INITIATE 5가 0, ABSOLUTE 1이 34입니다. */
    static final int MAX_STEP = 34;
    static final double DEFAULT_RATE = 0.5;
    static final double PROBLEM_PRIOR_STRENGTH = 5;

    // 학습 데이터가 거의 없을 때의 상식 수준 가중치: 어려울수록, 내 실력보다 높을수록 확률이 낮아집니다.
    private static final double[] PRIOR_WEIGHTS = {1.0, -2.0, -3.0, 1.0, 1.0, 1.0, 0.3};
    private static final double USER_PRIOR_STRENGTH = 3;
    private static final double TOPIC_PRIOR_STRENGTH = 2;
    private static final double EXPERIENCE_CAP = 300;
    private static final double MIN_RATE = 0.02;
    private static final double MAX_RATE = 0.98;
    private static final double LOGIT_SCALE = 4;

    private RecommendationFeatures() {}

    static double[] priorWeights() {
        return PRIOR_WEIGHTS.clone();
    }

    static int step(String rankType, int rankInt) {
        if (rankInt < 1 || rankInt > 5) throw new IllegalArgumentException("rank_int out of range: " + rankInt);
        return RankType.valueOf(rankType).ordinal() * 5 + (5 - rankInt);
    }

    /** 관측이 적을수록 {@code prior}에 가깝게 당기는 평활 비율입니다. */
    static double smooth(double passes, double attempts, double prior, double strength) {
        return (passes + strength * prior) / (attempts + strength);
    }

    record Problem(long id, int number, String title, String rankType, int rankInt,
                   List<String> tags, List<String> topics, int step) {
        static Problem of(long id, int number, String title, String rankType, int rankInt, List<String> tags) {
            return new Problem(id, number, title, rankType, rankInt, List.copyOf(tags),
                LearningReportScores.normalizedTopics(tags), RecommendationFeatures.step(rankType, rankInt));
        }
    }

    /** 사용자가 한 문제를 처음 제출해 채점된 결과입니다. */
    record Attempt(long problemId, LocalDateTime at, boolean passed) {}

    /** 일반 풀이에서 문제를 해결한 시각입니다. */
    record Solve(long problemId, LocalDateTime at) {}

    /** 어느 시점까지의 사용자 기록 요약입니다. 시간 순서대로 재생해 만듭니다. */
    static final class UserState {
        private int solved;
        private int maxSolvedStep;
        private int attempts;
        private int passes;
        private final Map<String, int[]> topics = new HashMap<>();

        void solved(Problem problem) {
            solved++;
            maxSolvedStep = Math.max(maxSolvedStep, problem.step());
        }

        void attempted(Problem problem, boolean passed) {
            attempts++;
            if (passed) passes++;
            for (String topic : problem.topics()) {
                int[] counts = topics.computeIfAbsent(topic, key -> new int[2]);
                counts[0]++;
                if (passed) counts[1]++;
            }
        }

        /** 해결 기록이 없으면 가장 쉬운 단계를 실력으로 봅니다. */
        int ability() {
            return solved > 0 ? maxSolvedStep : 0;
        }
    }

    /** 전체 기록을 한 번에 반영한 현재 상태입니다. 순서가 필요 없는 집계만 쓰므로 정렬하지 않습니다. */
    static UserState stateOf(Map<Long, Problem> catalog, List<Attempt> attempts, List<Solve> solves) {
        var state = new UserState();
        for (Solve solve : solves) {
            Problem problem = catalog.get(solve.problemId());
            if (problem != null) state.solved(problem);
        }
        for (Attempt attempt : attempts) {
            Problem problem = catalog.get(attempt.problemId());
            if (problem != null) state.attempted(problem, attempt.passed());
        }
        return state;
    }

    /**
     * @param problemRate 이 문제를 처음 제출한 다른 사용자들의 평활된 정답률
     * @param globalRate  전체 첫 제출 정답률(기록이 없으면 사용자·주제 정답률의 기준값)
     */
    static double[] vector(UserState user, Problem problem, double problemRate, double globalRate) {
        double userRate = smooth(user.passes, user.attempts, globalRate, USER_PRIOR_STRENGTH);
        double topicRate = userRate;
        if (!problem.topics().isEmpty()) {
            double sum = 0;
            for (String topic : problem.topics()) {
                int[] counts = user.topics.get(topic);
                sum += counts == null ? userRate : smooth(counts[1], counts[0], userRate, TOPIC_PRIOR_STRENGTH);
            }
            topicRate = sum / problem.topics().size();
        }
        double[] x = new double[SIZE];
        x[0] = 1;
        x[1] = (double) problem.step() / MAX_STEP;
        x[2] = (double) (problem.step() - user.ability()) / MAX_STEP;
        x[3] = scaledLogit(userRate);
        x[4] = scaledLogit(topicRate);
        x[5] = scaledLogit(problemRate);
        x[6] = Math.min(1, Math.log1p(user.solved) / Math.log1p(EXPERIENCE_CAP));
        return x;
    }

    /** 극단값이 가중치를 지배하지 않도록 비율을 자른 뒤 로짓으로 바꾸고 대략 [-1, 1]로 맞춥니다. */
    private static double scaledLogit(double rate) {
        double clipped = Math.min(MAX_RATE, Math.max(MIN_RATE, rate));
        return Math.log(clipped / (1 - clipped)) / LOGIT_SCALE;
    }
}
