package com.drewdrew0414.domain.recommendation;

import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Attempt;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Problem;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Solve;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.UserState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 학습된 로지스틱 회귀와, 이를 쓰는 데 필요한 문제별 집계를 묶은 불변 스냅샷입니다.
 *
 * @param source       {@code TRAINED}면 실제 기록으로 학습했고, {@code PRIOR}면 기록이 부족해 기본 가중치를 씁니다.
 * @param samples      학습에 쓸 수 있었던 (사용자, 문제) 첫 제출 표본 수
 * @param problemStats 문제 ID → {첫 제출 수, 첫 제출 정답 수}
 */
record RecommendationModel(String source, LogisticRegression regression, int samples, Instant trainedAt,
                           double globalRate, Map<Long, int[]> problemStats) {
    static final String TRAINED = "TRAINED";
    static final String PRIOR = "PRIOR";
    /** 이보다 적거나 한쪽 결과만 있으면 학습하지 않습니다. 소수의 기록이 가중치를 뒤집지 못하게 합니다. */
    static final int MIN_SAMPLES = 60;
    static final int MIN_PER_CLASS = 10;
    /** 사전 가중치로 끌어당기는 세기입니다. 표본이 수백 건을 넘으면 데이터가 주도합니다. */
    static final double L2 = 5.0;

    static RecommendationModel prior(Instant now) {
        return new RecommendationModel(PRIOR, new LogisticRegression(RecommendationFeatures.priorWeights()),
            0, now, RecommendationFeatures.DEFAULT_RATE, Map.of());
    }

    /** 문제를 처음 제출한 사용자들의 평활된 정답률입니다. 기록이 없는 새 문제는 전체 평균을 씁니다. */
    double problemRate(long problemId) {
        int[] counts = problemStats.get(problemId);
        if (counts == null) return globalRate;
        return RecommendationFeatures.smooth(counts[1], counts[0], globalRate, RecommendationFeatures.PROBLEM_PRIOR_STRENGTH);
    }

    double probability(UserState user, Problem problem) {
        return regression.probability(RecommendationFeatures.vector(user, problem, problemRate(problem.id()), globalRate));
    }

    /**
     * @param catalog  추천·학습 대상인 공개 연습 문제
     * @param attempts 사용자 ID → 문제별 첫 제출 결과
     * @param solves   사용자 ID → 일반 풀이 해결 기록
     */
    static RecommendationModel train(Map<Long, Problem> catalog, Map<Long, List<Attempt>> attempts,
                                     Map<Long, List<Solve>> solves, Instant now) {
        var counts = count(catalog, attempts);
        var samples = samples(catalog, attempts, solves, counts);
        int positives = 0;
        for (boolean passed : samples.y()) if (passed) positives++;
        int total = samples.y().length;
        double[] prior = RecommendationFeatures.priorWeights();
        if (total < MIN_SAMPLES || positives < MIN_PER_CLASS || total - positives < MIN_PER_CLASS)
            return new RecommendationModel(PRIOR, new LogisticRegression(prior), total, now,
                counts.globalRate(), counts.byProblem());
        var regression = LogisticRegression.fit(samples.x(), samples.y(), prior, L2);
        return new RecommendationModel(TRAINED, regression, total, now, counts.globalRate(), counts.byProblem());
    }

    /**
     * 사용자마다 시간 순서대로 기록을 재생하며 각 첫 제출 직전의 상태로 특징을 만듭니다.
     * 문제 정답률은 해당 표본 자신의 결과를 뺀(leave-one-out) 값을 써서 결과가 특징에 섞이지 않게 합니다.
     */
    static Samples samples(Map<Long, Problem> catalog, Map<Long, List<Attempt>> attempts,
                           Map<Long, List<Solve>> solves, Counts counts) {
        var rows = new ArrayList<double[]>();
        var labels = new ArrayList<Boolean>();
        // 사용자 순서를 고정해 같은 데이터에서는 부동소수 합산 순서까지 같게 합니다.
        for (var entry : new TreeMap<>(attempts).entrySet()) {
            var ordered = entry.getValue().stream().filter(a -> catalog.containsKey(a.problemId()))
                .sorted(Comparator.comparing(Attempt::at).thenComparingLong(Attempt::problemId)).toList();
            var solved = solves.getOrDefault(entry.getKey(), List.of()).stream()
                .filter(s -> catalog.containsKey(s.problemId()))
                .sorted(Comparator.comparing(Solve::at).thenComparingLong(Solve::problemId)).toList();
            var state = new UserState();
            int next = 0;
            for (Attempt attempt : ordered) {
                while (next < solved.size() && solved.get(next).at().isBefore(attempt.at()))
                    state.solved(catalog.get(solved.get(next++).problemId()));
                Problem problem = catalog.get(attempt.problemId());
                int[] stats = counts.byProblem().get(problem.id());
                double others = RecommendationFeatures.smooth(stats[1] - (attempt.passed() ? 1 : 0), stats[0] - 1,
                    counts.globalRate(), RecommendationFeatures.PROBLEM_PRIOR_STRENGTH);
                rows.add(RecommendationFeatures.vector(state, problem, others, counts.globalRate()));
                labels.add(attempt.passed());
                state.attempted(problem, attempt.passed());
            }
        }
        boolean[] y = new boolean[labels.size()];
        for (int i = 0; i < y.length; i++) y[i] = labels.get(i);
        return new Samples(rows.toArray(new double[0][]), y);
    }

    static Counts count(Map<Long, Problem> catalog, Map<Long, List<Attempt>> attempts) {
        var byProblem = new HashMap<Long, int[]>();
        long total = 0, passed = 0;
        for (var list : attempts.values()) {
            for (Attempt attempt : list) {
                if (!catalog.containsKey(attempt.problemId())) continue;
                int[] stats = byProblem.computeIfAbsent(attempt.problemId(), key -> new int[2]);
                stats[0]++;
                total++;
                if (attempt.passed()) {
                    stats[1]++;
                    passed++;
                }
            }
        }
        double globalRate = total == 0 ? RecommendationFeatures.DEFAULT_RATE : (double) passed / total;
        return new Counts(Map.copyOf(byProblem), globalRate);
    }

    record Samples(double[][] x, boolean[] y) {}

    record Counts(Map<Long, int[]> byProblem, double globalRate) {}
}
