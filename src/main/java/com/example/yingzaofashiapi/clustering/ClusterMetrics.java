package com.example.yingzaofashiapi.clustering;

import java.util.Arrays;
import java.util.List;

/**
 * 聚类质量评价指标。
 *
 * <ul>
 *   <li>轮廓系数 Silhouette ∈ [-1,1]，越大说明簇内紧凑、簇间分离；</li>
 *   <li>Davies-Bouldin 指数，越小说明簇间分离度越高；</li>
 *   <li>簇内平方和 Inertia，越小说明簇内越紧凑。</li>
 * </ul>
 * 轮廓系数为 O(n²) 复杂度，样本量较大时按等距抽样计算，兼顾精度与响应速度。
 */
public final class ClusterMetrics {

    private static final int MAX_SILHOUETTE_SAMPLE = 400;

    private ClusterMetrics() {
    }

    public static double silhouette(List<double[]> data, int[] labels, double[] weights) {
        int n = data.size();
        if (n < 3) return 0;

        int k = 0;
        for (int label : labels) k = Math.max(k, label + 1);
        int[] sizes = new int[k];
        for (int i = 0; i < n; i++) sizes[labels[i]]++;

        int stride = Math.max(1, n / MAX_SILHOUETTE_SAMPLE);
        double total = 0;
        int counted = 0;
        double[] sums = new double[k];

        for (int i = 0; i < n; i += stride) {
            Arrays.fill(sums, 0);
            for (int j = 0; j < n; j++) {
                if (i == j) continue;
                sums[labels[j]] += WeightedKMeans.distance(data.get(i), data.get(j), weights);
            }
            int own = labels[i];
            double a = sizes[own] > 1 ? sums[own] / (sizes[own] - 1) : 0;
            double b = Double.MAX_VALUE;
            for (int c = 0; c < k; c++) {
                if (c != own && sizes[c] > 0) b = Math.min(b, sums[c] / sizes[c]);
            }
            if (b == Double.MAX_VALUE) continue;
            double denom = Math.max(a, b);
            total += denom == 0 ? 0 : (b - a) / denom;
            counted++;
        }
        return counted == 0 ? 0 : total / counted;
    }

    public static double daviesBouldin(List<double[]> data, int[] labels, double[][] centroids, double[] weights) {
        int k = centroids.length;
        if (k < 2) return 0;
        double[] spread = new double[k];
        int[] counts = new int[k];
        for (int i = 0; i < data.size(); i++) {
            double d = WeightedKMeans.distance(data.get(i), centroids[labels[i]], weights);
            spread[labels[i]] += d;
            counts[labels[i]]++;
        }
        for (int c = 0; c < k; c++) {
            spread[c] = counts[c] > 0 ? spread[c] / counts[c] : 0;
        }
        double sum = 0;
        int valid = 0;
        for (int i = 0; i < k; i++) {
            double worst = -1;
            for (int j = 0; j < k; j++) {
                if (i == j) continue;
                double centerDistance = WeightedKMeans.distance(centroids[i], centroids[j], weights);
                if (centerDistance <= 0) continue;
                worst = Math.max(worst, (spread[i] + spread[j]) / centerDistance);
            }
            if (worst >= 0) {
                sum += worst;
                valid++;
            }
        }
        return valid == 0 ? 0 : sum / valid;
    }
}
