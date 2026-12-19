package com.drewdrew0414.domain.recommendation;

/**
 * 사전 가중치 쪽으로 규제하는 이진 로지스틱 회귀입니다.
 *
 * <p>뉴턴 방법(IRLS)으로 학습하므로 학습률이 필요 없고, 같은 입력에는 항상 같은 가중치가 나옵니다.
 * 규제는 0이 아니라 사전 가중치로 끌어당기므로 데이터가 적을 때는 사전 가중치에 머물고,
 * 데이터가 쌓일수록 데이터가 가중치를 결정합니다.
 */
final class LogisticRegression {
    private static final int MAX_ITERATIONS = 50;
    private static final int MAX_BACKTRACKS = 30;
    private static final double TOLERANCE = 1e-9;
    private static final double SINGULAR = 1e-12;

    private final double[] weights;

    LogisticRegression(double[] weights) {
        this.weights = weights.clone();
    }

    double[] weights() {
        return weights.clone();
    }

    double probability(double[] features) {
        if (features.length != weights.length) throw new IllegalArgumentException("feature size mismatch");
        return sigmoid(dot(weights, features));
    }

    /** 큰 양수·음수에서도 overflow 없이 (0, 1) 범위를 유지합니다. */
    static double sigmoid(double z) {
        if (z >= 0) return 1 / (1 + Math.exp(-z));
        double e = Math.exp(z);
        return e / (1 + e);
    }

    /**
     * @param x     표본별 특징 벡터. 모든 행의 길이는 {@code prior}와 같아야 합니다.
     * @param y     표본별 결과(성공이면 true)
     * @param prior 사전 가중치. 데이터가 없으면 그대로 반환됩니다.
     * @param l2    사전 가중치로 끌어당기는 세기(양수). 클수록 데이터가 적을 때 사전 가중치에 오래 머뭅니다.
     */
    static LogisticRegression fit(double[][] x, boolean[] y, double[] prior, double l2) {
        int d = prior.length;
        int n = x.length;
        validate(x, y, prior, l2);

        double[] w = prior.clone();
        double loss = loss(x, y, w, prior, l2);
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
            double[] gradient = new double[d];
            double[][] hessian = new double[d][d];
            for (int j = 0; j < d; j++) {
                gradient[j] = l2 * (w[j] - prior[j]);
                hessian[j][j] = l2;
            }
            for (int i = 0; i < n; i++) {
                double p = sigmoid(dot(w, x[i]));
                double residual = p - (y[i] ? 1 : 0);
                double curvature = p * (1 - p);
                for (int j = 0; j < d; j++) {
                    gradient[j] += residual * x[i][j];
                    for (int k = 0; k < d; k++) hessian[j][k] += curvature * x[i][j] * x[i][k];
                }
            }
            double[] direction = solve(hessian, gradient);

            // 분리 가능한 데이터에서 뉴턴 단계가 튀지 않도록, 손실이 줄어드는 가장 큰 보폭만 받아들입니다.
            double scale = 1;
            double[] next = null;
            double nextLoss = loss;
            for (int attempt = 0; attempt < MAX_BACKTRACKS; attempt++) {
                double[] candidate = new double[d];
                for (int j = 0; j < d; j++) candidate[j] = w[j] - scale * direction[j];
                double candidateLoss = loss(x, y, candidate, prior, l2);
                if (Double.isFinite(candidateLoss) && candidateLoss <= loss) {
                    next = candidate;
                    nextLoss = candidateLoss;
                    break;
                }
                scale /= 2;
            }
            if (next == null) break;

            double change = 0;
            for (int j = 0; j < d; j++) change = Math.max(change, Math.abs(next[j] - w[j]));
            w = next;
            loss = nextLoss;
            if (change < TOLERANCE) break;
        }
        return new LogisticRegression(w);
    }

    private static void validate(double[][] x, boolean[] y, double[] prior, double l2) {
        if (prior.length == 0) throw new IllegalArgumentException("prior must not be empty");
        if (y.length != x.length) throw new IllegalArgumentException("features and labels differ in length");
        if (!(l2 > 0) || !Double.isFinite(l2)) throw new IllegalArgumentException("l2 must be positive and finite");
        for (double value : prior)
            if (!Double.isFinite(value)) throw new IllegalArgumentException("prior must be finite");
        for (double[] row : x) {
            if (row.length != prior.length) throw new IllegalArgumentException("feature size mismatch");
            for (double value : row)
                if (!Double.isFinite(value)) throw new IllegalArgumentException("features must be finite");
        }
    }

    /** 평균이 아닌 합 형태의 로그 손실에 사전 가중치와의 거리 제곱을 더한 값입니다. */
    private static double loss(double[][] x, boolean[] y, double[] w, double[] prior, double l2) {
        double total = 0;
        for (int i = 0; i < x.length; i++) {
            double z = dot(w, x[i]);
            total += softplus(z) - (y[i] ? z : 0);
        }
        double penalty = 0;
        for (int j = 0; j < w.length; j++) penalty += (w[j] - prior[j]) * (w[j] - prior[j]);
        return total + 0.5 * l2 * penalty;
    }

    private static double softplus(double z) {
        return Math.max(z, 0) + Math.log1p(Math.exp(-Math.abs(z)));
    }

    private static double dot(double[] a, double[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += a[i] * b[i];
        return sum;
    }

    /** 부분 피벗팅 가우스 소거법입니다. 헤세 행렬은 l2 때문에 항상 양의 정부호라 특이 행렬이 되지 않습니다. */
    private static double[] solve(double[][] matrix, double[] rhs) {
        int d = rhs.length;
        double[][] a = new double[d][d + 1];
        for (int i = 0; i < d; i++) {
            System.arraycopy(matrix[i], 0, a[i], 0, d);
            a[i][d] = rhs[i];
        }
        for (int col = 0; col < d; col++) {
            int pivot = col;
            for (int row = col + 1; row < d; row++)
                if (Math.abs(a[row][col]) > Math.abs(a[pivot][col])) pivot = row;
            if (Math.abs(a[pivot][col]) < SINGULAR) throw new IllegalStateException("singular matrix");
            double[] swap = a[col];
            a[col] = a[pivot];
            a[pivot] = swap;
            for (int row = col + 1; row < d; row++) {
                double factor = a[row][col] / a[col][col];
                for (int k = col; k <= d; k++) a[row][k] -= factor * a[col][k];
            }
        }
        double[] result = new double[d];
        for (int i = d - 1; i >= 0; i--) {
            double sum = a[i][d];
            for (int k = i + 1; k < d; k++) sum -= a[i][k] * result[k];
            result[i] = sum / a[i][i];
        }
        return result;
    }
}
