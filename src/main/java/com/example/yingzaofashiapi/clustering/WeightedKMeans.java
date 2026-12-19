package com.example.yingzaofashiapi.clustering;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * 加权 K-Means++ 聚类算法（论文核心算法实现）。
 *
 * <p>算法流程：
 * <ol>
 *   <li><b>K-Means++ 初始化</b>：首个质心随机选取，后续质心按 D(x)² 概率采样，消除随机初始化导致的空簇与局部最优。</li>
 *   <li><b>加权分配</b>：d_w(x, c) = sqrt( Σ_j w_j (x_j - c_j)² )，权重 w_j 表征第 j 维特征对聚类的贡献。</li>
 *   <li><b>权重自学习</b>：w_j = 1 / Σ_t (D_j / D_t)^(1/(β-1))，其中 D_j = Σ_i (x_ij - c_ij)² 为第 j 维的簇内散度。
 *       当 β=3 时，散度大的维度获得更小权重（噪声抑制），散度小的维度获得更大权重（特征强化）。</li>
 *   <li><b>收敛判定</b>：标签不再变化或质心相对位移小于阈值，或达到最大迭代次数。</li>
 * </ol>
 * 通过固定随机种子，同一数据集、同一 k 值可复现完全一致的聚类结果。
 */
public final class WeightedKMeans {

    private static final double DEFAULT_BETA = 3.0;
    private static final double EPS = 1e-12;

    private WeightedKMeans() {
    }

    public static Result fit(List<double[]> data, int k) {
        return fit(data, k, DEFAULT_BETA, 42L, 100);
    }

    public static Result fit(List<double[]> data, int k, double beta, long seed, int maxIter) {
        int n = data.size();
        if (n == 0) {
            return new Result(new int[0], new double[0][], new double[0], 0, 0, true);
        }
        int dim = data.get(0).length;
        if (k >= n) {
            int[] labels = new int[n];
            for (int i = 0; i < n; i++) labels[i] = i;
            return new Result(labels, copy(data), uniform(dim), 0, 1, true);
        }

        double[] weights = uniform(dim);
        Random random = new Random(seed);
        double[][] centroids = initPlusPlus(data, k, random);
        int[] labels = new int[n];
        Arrays.fill(labels, -1);

        double inertia = 0;
        int iterations = 0;
        boolean converged = false;

        for (int iter = 0; iter < maxIter; iter++) {
            iterations = iter + 1;
            boolean changed = false;

            // 1. 加权距离分配
            for (int i = 0; i < n; i++) {
                double[] point = data.get(i);
                int best = 0;
                double bestDistance = distance(point, centroids[0], weights);
                for (int c = 1; c < k; c++) {
                    double d = distance(point, centroids[c], weights);
                    if (d < bestDistance) {
                        bestDistance = d;
                        best = c;
                    }
                }
                if (labels[i] != best) {
                    labels[i] = best;
                    changed = true;
                }
            }

            // 2. 更新质心
            double[][] next = new double[k][dim];
            int[] counts = new int[k];
            for (int i = 0; i < n; i++) {
                double[] point = data.get(i);
                int c = labels[i];
                for (int d = 0; d < dim; d++) next[c][d] += point[d];
                counts[c]++;
            }
            double maxShift = 0;
            for (int c = 0; c < k; c++) {
                if (counts[c] > 0) {
                    for (int d = 0; d < dim; d++) next[c][d] /= counts[c];
                    for (int d = 0; d < dim; d++) {
                        maxShift = Math.max(maxShift, Math.abs(next[c][d] - centroids[c][d]));
                    }
                } else {
                    next[c] = farthestPoint(data, centroids, labels, weights);
                }
            }
            centroids = next;

            // 3. 权重自学习（公式 14）；权重变化也会改变下一轮加权距离，
            // 因此必须同时等到“标签不变 + 质心稳定 + 权重稳定”才能判定收敛。
            double[] nextWeights = learnWeights(data, labels, centroids, beta);
            double weightShift = 0;
            for (int d = 0; d < dim; d++) {
                weightShift = Math.max(weightShift, Math.abs(nextWeights[d] - weights[d]));
            }
            weights = nextWeights;

            inertia = inertia(data, labels, centroids, weights);
            if (!changed && maxShift < 1e-7 && weightShift < 1e-9) {
                converged = true;
                break;
            }
        }

        return new Result(labels, centroids, weights, inertia, iterations, converged);
    }

    /** K-Means++ 初始化：概率采样与最近质心距离的平方成正比。 */
    private static double[][] initPlusPlus(List<double[]> data, int k, Random random) {
        int n = data.size();
        int dim = data.get(0).length;
        double[][] centroids = new double[k][dim];
        centroids[0] = data.get(random.nextInt(n)).clone();

        double[] minDist = new double[n];
        Arrays.fill(minDist, Double.MAX_VALUE);
        for (int c = 1; c < k; c++) {
            double sum = 0;
            for (int i = 0; i < n; i++) {
                double d = squaredEuclidean(data.get(i), centroids[c - 1]);
                if (d < minDist[i]) minDist[i] = d;
                sum += minDist[i];
            }
            int chosen;
            if (sum <= 0) {
                chosen = random.nextInt(n);
            } else {
                double target = random.nextDouble() * sum;
                double acc = 0;
                chosen = n - 1;
                for (int i = 0; i < n; i++) {
                    acc += minDist[i];
                    if (acc >= target) {
                        chosen = i;
                        break;
                    }
                }
            }
            centroids[c] = data.get(chosen).clone();
        }
        return centroids;
    }

    /** 空簇修复：把离自身质心最远的样本作为新的质心。 */
    private static double[] farthestPoint(List<double[]> data, double[][] centroids, int[] labels, double[] weights) {
        double[] best = data.get(0).clone();
        double maxDistance = -1;
        for (int i = 0; i < data.size(); i++) {
            int c = labels[i] < 0 ? 0 : labels[i];
            double d = distance(data.get(i), centroids[c], weights);
            if (d > maxDistance) {
                maxDistance = d;
                best = data.get(i).clone();
            }
        }
        return best;
    }

    /**
     * Z-score 标准化：消除量纲差异，使“经度（度）”与“批次（序数）”具有可比性。
     * 零方差维度直接置 0，并在权重学习中自动剔除，避免常数维度被误判为强特征。
     */
    public static List<double[]> standardize(List<double[]> data) {
        int n = data.size();
        if (n == 0) return data;
        int dim = data.get(0).length;
        double[] mean = new double[dim];
        double[] std = new double[dim];
        for (double[] vector : data) {
            for (int d = 0; d < dim; d++) mean[d] += vector[d];
        }
        for (int d = 0; d < dim; d++) mean[d] /= n;
        for (double[] vector : data) {
            for (int d = 0; d < dim; d++) {
                double diff = vector[d] - mean[d];
                std[d] += diff * diff;
            }
        }
        for (int d = 0; d < dim; d++) std[d] = Math.sqrt(std[d] / n);
        List<double[]> standardized = new java.util.ArrayList<>(n);
        for (double[] vector : data) {
            double[] z = new double[dim];
            for (int d = 0; d < dim; d++) {
                z[d] = std[d] < 1e-9 ? 0 : (vector[d] - mean[d]) / std[d];
            }
            standardized.add(z);
        }
        return standardized;
    }

    /**
     * 权重更新公式：w_j = 1 / Σ_t (D_j / D_t)^(1/(β-1))。
     * 对近似常数的维度（簇内散度远小于平均水平）不赋权，避免权重被噪声维度劫持。
     */
    private static double[] learnWeights(List<double[]> data, int[] labels, double[][] centroids, double beta) {
        int dim = centroids[0].length;
        double[] scatter = new double[dim];
        for (int i = 0; i < data.size(); i++) {
            double[] point = data.get(i);
            double[] center = centroids[labels[i]];
            for (int d = 0; d < dim; d++) {
                double diff = point[d] - center[d];
                scatter[d] += diff * diff;
            }
        }
        double meanScatter = 0;
        for (double value : scatter) meanScatter += value;
        meanScatter /= Math.max(dim, 1);
        double floor = Math.max(1e-9, meanScatter * 0.01);

        double exponent = 1.0 / Math.max(beta - 1.0, EPS);
        double[] weights = new double[dim];
        double sum = 0;
        for (int j = 0; j < dim; j++) {
            if (scatter[j] <= floor) continue;
            double denominator = 0;
            for (int t = 0; t < dim; t++) {
                if (scatter[t] <= floor) continue;
                denominator += Math.pow(scatter[j] / scatter[t], exponent);
            }
            weights[j] = denominator <= 0 ? 0 : 1.0 / denominator;
            sum += weights[j];
        }
        if (sum <= 0) return uniform(dim);
        for (int d = 0; d < dim; d++) weights[d] /= sum;
        return weights;
    }

    public static double inertia(List<double[]> data, int[] labels, double[][] centroids, double[] weights) {
        double total = 0;
        for (int i = 0; i < data.size(); i++) {
            double d = distance(data.get(i), centroids[labels[i]], weights);
            total += d * d;
        }
        return total;
    }

    public static double distance(double[] a, double[] b, double[] weights) {
        double sum = 0;
        for (int d = 0; d < a.length; d++) {
            double diff = a[d] - b[d];
            sum += weights[d] * diff * diff;
        }
        return Math.sqrt(sum);
    }

    private static double squaredEuclidean(double[] a, double[] b) {
        double sum = 0;
        for (int d = 0; d < a.length; d++) {
            double diff = a[d] - b[d];
            sum += diff * diff;
        }
        return sum;
    }

    /** 权重归一化（报告展示用）。 */
    public static double[] normalized(double[] weights) {
        double[] out = new double[weights.length];
        double sum = 0;
        for (double w : weights) sum += w;
        if (sum <= 0) return uniform(weights.length);
        for (int i = 0; i < weights.length; i++) out[i] = weights[i] / sum;
        return out;
    }

    private static double[] uniform(int dim) {
        double[] w = new double[dim];
        Arrays.fill(w, 1.0 / dim);
        return w;
    }

    private static double[][] copy(List<double[]> data) {
        double[][] out = new double[data.size()][];
        for (int i = 0; i < data.size(); i++) out[i] = data.get(i).clone();
        return out;
    }

    /** 聚类结果（标签、质心、权重、簇内平方和、迭代次数、是否收敛）。 */
    public static final class Result {
        public final int[] labels;
        public final double[][] centroids;
        public final double[] weights;
        public final double inertia;
        public final int iterations;
        public final boolean converged;

        Result(int[] labels, double[][] centroids, double[] weights, double inertia, int iterations, boolean converged) {
            this.labels = labels;
            this.centroids = centroids;
            this.weights = weights;
            this.inertia = inertia;
            this.iterations = iterations;
            this.converged = converged;
        }
    }
}
