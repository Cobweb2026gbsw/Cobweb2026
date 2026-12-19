package com.drewdrew0414.domain.recommendation;

import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Attempt;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Problem;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.Solve;
import com.drewdrew0414.domain.recommendation.RecommendationFeatures.UserState;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecommendationModelTest {
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 1, 1, 0, 0);
    private static final Instant NOW = Instant.parse("2026-12-17T00:00:00Z");
    private static final String[] RANKS = {"INITIATE", "SKILLED", "ELITE", "EXPERT", "LEGEND", "MYTHIC", "ABSOLUTE"};

    private static Problem problem(long id, int step, String... tags) {
        return Problem.of(id, (int) id, "문제 " + id, RANKS[step / 5], 5 - step % 5, List.of(tags));
    }

    private static Map<Long, Problem> catalog(Problem... problems) {
        var result = new LinkedHashMap<Long, Problem>();
        for (Problem problem : problems) result.put(problem.id(), problem);
        return result;
    }

    private static double scaledLogit(double rate) {
        return Math.log(rate / (1 - rate)) / 4;
    }

    @Test void stepMatchesTheDatabaseRankFormula() {
        assertEquals(0, RecommendationFeatures.step("INITIATE", 5));
        assertEquals(4, RecommendationFeatures.step("INITIATE", 1));
        assertEquals(5, RecommendationFeatures.step("SKILLED", 5));
        assertEquals(17, RecommendationFeatures.step("EXPERT", 3));
        assertEquals(RecommendationFeatures.MAX_STEP, RecommendationFeatures.step("ABSOLUTE", 1));
        assertThrows(IllegalArgumentException.class, () -> RecommendationFeatures.step("INITIATE", 0));
        assertThrows(IllegalArgumentException.class, () -> RecommendationFeatures.step("INITIATE", 6));
        assertThrows(IllegalArgumentException.class, () -> RecommendationFeatures.step("NOVICE", 3));
    }

    @Test void topicsComeFromTheSharedLearningReportMapping() {
        assertEquals(List.of("문자열", "정렬", "탐색"),
            Problem.of(1, 1, "t", "SKILLED", 5, List.of("정렬·탐색", "문자열")).topics());
        assertEquals(List.of(), Problem.of(2, 2, "t", "SKILLED", 5, List.of("작성자가 만든 태그")).topics());
    }

    @Test void samplesOnlySeeTheHistoryBeforeEachFirstSubmission() {
        var p1 = problem(1, 0);
        var p2 = problem(2, 5);
        var p3 = problem(3, 10);
        var catalog = catalog(p1, p2, p3);
        var attempts = Map.of(1L, List.of(
            // 입력 순서를 섞어도 시간 순서로 재생해야 합니다.
            new Attempt(3, T0.plusMinutes(3), true),
            new Attempt(1, T0.plusMinutes(0), true),
            new Attempt(2, T0.plusMinutes(2), false)));
        var solves = Map.of(1L, List.of(new Solve(1, T0.plusMinutes(1)), new Solve(3, T0.plusMinutes(4))));

        var counts = RecommendationModel.count(catalog, attempts);
        var samples = RecommendationModel.samples(catalog, attempts, solves, counts);

        assertArrayEquals(new boolean[] {true, false, true}, samples.y());
        double global = 2.0 / 3.0;
        double[] first = samples.x()[0], second = samples.x()[1], third = samples.x()[2];
        // 첫 제출 전에는 기록이 없으므로 사용자 정답률은 전체 평균이고 경험·실력은 0입니다.
        assertEquals(0, first[6], 1e-12);
        assertEquals(0, first[2], 1e-12);
        assertEquals(scaledLogit(global), first[3], 1e-9);
        // 1번 해결(t=1)은 t=2 제출부터 반영되고, 3번 해결(t=4)은 어느 표본에도 새어 들어가지 않습니다.
        double experience = Math.log1p(1) / Math.log1p(300);
        assertEquals(experience, second[6], 1e-12);
        assertEquals(experience, third[6], 1e-12);
        assertEquals(5.0 / 34, second[2], 1e-12);
        assertEquals(10.0 / 34, third[2], 1e-12);
        // 3번째 제출 직전 기록은 {1번 정답, 2번 오답}입니다.
        assertEquals(scaledLogit((1 + 3 * global) / (2 + 3)), third[3], 1e-9);
        // 문제 정답률은 자기 자신 외의 제출이 없으므로 모두 전체 평균입니다.
        for (double[] row : samples.x()) assertEquals(scaledLogit(global), row[5], 1e-9);
        for (double[] row : samples.x()) assertEquals(1.0, row[0], 0);
    }

    @Test void aSamplesProblemRateExcludesItsOwnOutcome() {
        var p = problem(1, 5);
        var catalog = catalog(p);
        var attempts = Map.of(
            1L, List.of(new Attempt(1, T0, true)),
            2L, List.of(new Attempt(1, T0, false)));
        var samples = RecommendationModel.samples(catalog, attempts, Map.of(),
            RecommendationModel.count(catalog, attempts));
        // 전체 정답률 0.5, 상대방 1건만 반영한 평활값입니다. 합격자는 불합격 1건을, 불합격자는 합격 1건을 봅니다.
        assertEquals(scaledLogit((0 + 5 * 0.5) / (1 + 5)), samples.x()[0][5], 1e-9);
        assertEquals(scaledLogit((1 + 5 * 0.5) / (1 + 5)), samples.x()[1][5], 1e-9);
        assertTrue(samples.x()[0][5] < samples.x()[1][5]);
    }

    @Test void attemptsOnProblemsOutsideTheCatalogAreIgnored() {
        var catalog = catalog(problem(1, 0));
        var attempts = Map.of(1L, List.of(new Attempt(1, T0, true), new Attempt(99, T0.plusMinutes(1), false)));
        var counts = RecommendationModel.count(catalog, attempts);
        assertEquals(1, RecommendationModel.samples(catalog, attempts, Map.of(), counts).y().length);
        assertEquals(1.0, counts.globalRate(), 0);
        assertNull(counts.byProblem().get(99L));
    }

    @Test void tooLittleOrOneSidedDataKeepsThePriorWeights() {
        var catalog = catalog(problem(1, 0), problem(2, 10));
        var few = new LinkedHashMap<Long, List<Attempt>>();
        for (long user = 1; user <= 5; user++)
            few.put(user, List.of(new Attempt(1, T0, user % 2 == 0), new Attempt(2, T0.plusMinutes(1), user % 2 == 1)));
        var tooFew = RecommendationModel.train(catalog, few, Map.of(), NOW);
        assertEquals(RecommendationModel.PRIOR, tooFew.source());
        assertEquals(10, tooFew.samples());
        assertArrayEquals(RecommendationFeatures.priorWeights(), tooFew.regression().weights(), 0);

        var oneSided = new LinkedHashMap<Long, List<Attempt>>();
        for (long user = 1; user <= 100; user++) oneSided.put(user, List.of(new Attempt(1, T0, true)));
        var passesOnly = RecommendationModel.train(catalog, oneSided, Map.of(), NOW);
        assertEquals(RecommendationModel.PRIOR, passesOnly.source());
        assertEquals(100, passesOnly.samples());
        assertArrayEquals(RecommendationFeatures.priorWeights(), passesOnly.regression().weights(), 0);
    }

    @Test void enoughMixedDataTrainsAModelThatPrefersEasierProblems() {
        var world = syntheticWorld(11);
        var model = RecommendationModel.train(world.catalog(), world.attempts(), world.solves(), NOW);

        assertEquals(RecommendationModel.TRAINED, model.source());
        assertTrue(model.samples() > 2000, "samples=" + model.samples());
        assertEquals(NOW, model.trainedAt());
        var again = RecommendationModel.train(world.catalog(), world.attempts(), world.solves(), NOW);
        assertArrayEquals(model.regression().weights(), again.regression().weights(), 0, "학습은 결정적이어야 합니다.");

        // 실력이 중간(15단계까지 해결)인 사용자에게 쉬운 문제가 어려운 문제보다 훨씬 맞힐 만해야 합니다.
        var user = new UserState();
        var solvedMid = world.catalog().get(16L);
        for (int i = 0; i < 10; i++) user.solved(solvedMid);
        for (int i = 0; i < 10; i++) user.attempted(solvedMid, true);
        double easy = model.probability(user, world.catalog().get(4L));
        double hard = model.probability(user, world.catalog().get(31L));
        assertTrue(easy > hard + 0.3, "easy=" + easy + " hard=" + hard);
    }

    @Test void thePriorAloneRanksEasierProblemsHigherForANewUser() {
        var prior = RecommendationModel.prior(NOW);
        var user = new UserState();
        double previous = 1;
        for (int step = 0; step <= RecommendationFeatures.MAX_STEP; step += 2) {
            double probability = prior.probability(user, problem(step + 1L, step));
            assertTrue(probability > 0 && probability < 1);
            assertTrue(probability < previous, "step " + step);
            previous = probability;
        }
        assertEquals(RecommendationModel.PRIOR, prior.source());
        assertEquals(0, prior.samples());
        assertEquals(RecommendationFeatures.DEFAULT_RATE, prior.problemRate(12345), 0);
    }

    @Test void aProblemWithFirstSubmissionHistoryMovesItsRateTowardTheObservedOutcomes() {
        var p = problem(1, 5);
        var model = new RecommendationModel(RecommendationModel.PRIOR,
            new LogisticRegression(RecommendationFeatures.priorWeights()), 0, NOW, 0.5,
            Map.of(1L, new int[] {50, 5}));
        assertTrue(model.problemRate(1) < 0.2);
        assertEquals(0.5, model.problemRate(2), 0);
        var user = new UserState();
        assertTrue(model.probability(user, p) < RecommendationModel.prior(NOW).probability(user, p));
    }

    /** 숨은 실력과 문제 단계의 차이로 결과가 정해지는 합성 데이터입니다. 난수 시드가 고정돼 항상 같습니다. */
    private record World(Map<Long, Problem> catalog, Map<Long, List<Attempt>> attempts, Map<Long, List<Solve>> solves) {}

    private static World syntheticWorld(long seed) {
        var random = new Random(seed);
        var problems = new Problem[35];
        for (int step = 0; step < problems.length; step++) problems[step] = problem(step + 1L, step, step % 2 == 0 ? "구현" : "수학");
        var catalog = catalog(problems);
        var attempts = new LinkedHashMap<Long, List<Attempt>>();
        var solves = new LinkedHashMap<Long, List<Solve>>();
        for (long user = 1; user <= 150; user++) {
            double ability = random.nextDouble() * 30;
            var order = new ArrayList<Problem>(catalog.values());
            java.util.Collections.shuffle(order, random);
            var myAttempts = new ArrayList<Attempt>();
            var mySolves = new ArrayList<Solve>();
            for (int k = 0; k < 20; k++) {
                Problem target = order.get(k);
                boolean passed = random.nextDouble() < LogisticRegression.sigmoid(0.5 - 0.35 * (target.step() - ability));
                LocalDateTime at = T0.plusMinutes(k * 2L);
                myAttempts.add(new Attempt(target.id(), at, passed));
                if (passed) mySolves.add(new Solve(target.id(), at.plusMinutes(1)));
            }
            attempts.put(user, myAttempts);
            solves.put(user, mySolves);
        }
        return new World(catalog, attempts, solves);
    }
}
