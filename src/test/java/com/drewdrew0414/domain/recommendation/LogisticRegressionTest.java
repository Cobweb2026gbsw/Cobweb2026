package com.drewdrew0414.domain.recommendation;

import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LogisticRegressionTest {
    @Test void sigmoidStaysInRangeWithoutOverflow() {
        assertEquals(0.5, LogisticRegression.sigmoid(0), 1e-12);
        assertEquals(1.0, LogisticRegression.sigmoid(1000), 0);
        assertEquals(0.0, LogisticRegression.sigmoid(-1000), 0);
        assertFalse(Double.isNaN(LogisticRegression.sigmoid(Double.MAX_VALUE)));
        assertEquals(1 - LogisticRegression.sigmoid(2.5), LogisticRegression.sigmoid(-2.5), 1e-12);
    }

    @Test void recoversTheSizeAndDirectionOfAKnownRelationship() {
        double[] truth = {-0.5, 2.0, -3.0};
        var random = new Random(42);
        int n = 4000;
        var x = new double[n][];
        var y = new boolean[n];
        for (int i = 0; i < n; i++) {
            x[i] = new double[] {1, random.nextDouble() * 2 - 1, random.nextDouble() * 2 - 1};
            y[i] = random.nextDouble() < LogisticRegression.sigmoid(truth[0] + truth[1] * x[i][1] + truth[2] * x[i][2]);
        }
        double[] learned = LogisticRegression.fit(x, y, new double[3], 0.01).weights();
        for (int j = 0; j < truth.length; j++) assertEquals(truth[j], learned[j], 0.35, "weight " + j);
    }

    @Test void trainingTheSameDataTwiceGivesTheSameWeights() {
        var random = new Random(7);
        var x = new double[300][];
        var y = new boolean[300];
        for (int i = 0; i < x.length; i++) {
            x[i] = new double[] {1, random.nextDouble()};
            y[i] = random.nextBoolean();
        }
        assertArrayEquals(LogisticRegression.fit(x, y, new double[] {0.5, -0.5}, 5).weights(),
            LogisticRegression.fit(x, y, new double[] {0.5, -0.5}, 5).weights(), 0);
    }

    @Test void withoutDataTheWeightsStayExactlyAtThePrior() {
        double[] prior = {1.0, -2.0, 0.25};
        assertArrayEquals(prior, LogisticRegression.fit(new double[0][], new boolean[0], prior, 5).weights(), 0);
    }

    @Test void aStrongPriorResistsAHandfulOfContraryExamplesWhileAWeakOneFollowsThem() {
        double[] prior = {0, 2};
        var x = new double[5][];
        var y = new boolean[5];
        for (int i = 0; i < x.length; i++) x[i] = new double[] {1, 1};
        double[] strong = LogisticRegression.fit(x, y, prior, 1000).weights();
        double[] weak = LogisticRegression.fit(x, y, prior, 0.01).weights();
        assertEquals(0, strong[0], 0.05);
        assertEquals(2, strong[1], 0.05);
        assertTrue(weak[0] + weak[1] < -4, "weak prior should move toward the observed failures: " + (weak[0] + weak[1]));
    }

    @Test void perfectlySeparableDataStaysFiniteAndConfident() {
        var x = new double[200][];
        var y = new boolean[200];
        for (int i = 0; i < x.length; i++) {
            double value = (i - 100) / 100.0;
            x[i] = new double[] {1, value};
            y[i] = value > 0;
        }
        var model = LogisticRegression.fit(x, y, new double[2], 0.1);
        for (double weight : model.weights()) assertTrue(Double.isFinite(weight));
        assertTrue(model.probability(new double[] {1, 1}) > 0.9);
        assertTrue(model.probability(new double[] {1, -1}) < 0.1);
    }

    @Test void rejectsMalformedInput() {
        double[] prior = {0, 0};
        double[][] x = {{1, 1}};
        boolean[] y = {true};
        assertThrows(IllegalArgumentException.class, () -> LogisticRegression.fit(x, new boolean[2], prior, 1));
        assertThrows(IllegalArgumentException.class, () -> LogisticRegression.fit(x, y, prior, 0));
        assertThrows(IllegalArgumentException.class, () -> LogisticRegression.fit(x, y, prior, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> LogisticRegression.fit(x, y, new double[0], 1));
        assertThrows(IllegalArgumentException.class, () -> LogisticRegression.fit(new double[][] {{1, 1, 1}}, y, prior, 1));
        assertThrows(IllegalArgumentException.class, () -> LogisticRegression.fit(new double[][] {{1, Double.NaN}}, y, prior, 1));
        assertThrows(IllegalArgumentException.class, () -> LogisticRegression.fit(x, y, new double[] {0, Double.POSITIVE_INFINITY}, 1));
        assertThrows(IllegalArgumentException.class, () -> new LogisticRegression(prior).probability(new double[3]));
    }

    @Test void weightsAreDefensivelyCopied() {
        double[] weights = {1, 2};
        var model = new LogisticRegression(weights);
        weights[0] = 99;
        model.weights()[1] = 99;
        assertArrayEquals(new double[] {1, 2}, model.weights(), 0);
    }
}
