package com.example.yingzaofashiapi.dao;

import lombok.Data;

import java.util.List;

/**
 * 加权 K-Means++ 聚类分析报告：算法参数 + 质量指标 + 特征权重 + 聚类画像。
 */
@Data
public class ClusteringReportDTO {

    private String algorithm = "分层空间约束---加权 K-Means++";
    private Integer k;
    private Double beta;
    private Integer totalPoints;
    private Integer regionCount;
    private Long elapsedMs;
    /** 12 维特征名称，与特征权重一一对应。 */
    private List<String> dimensions;
    /** 归一化后的特征权重（越大表示该维度对聚类的贡献越强）。 */
    private List<FeatureWeight> featureWeights;
    private Metrics metrics;
    private List<ClusterProfileDTO> clusters;

    @Data
    public static class FeatureWeight {
        private String name;
        private Double weight;

        public FeatureWeight() {
        }

        public FeatureWeight(String name, Double weight) {
            this.name = name;
            this.weight = weight;
        }
    }

    @Data
    public static class Metrics {
        /** 轮廓系数，越大越好。 */
        private Double silhouette;
        /** Davies-Bouldin 指数，越小越好。 */
        private Double daviesBouldin;
        /** 簇内平方和，越小越好。 */
        private Double inertia;
        /** 加权迭代总次数。 */
        private Integer iterations;
    }
}
