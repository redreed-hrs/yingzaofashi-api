package com.example.yingzaofashiapi.dao;

import lombok.Data;

import java.util.List;

/**
 * 时空演化分析报告：按朝代分别执行加权 K-Means++，再跨朝代匹配成演化链。
 */
@Data
public class EvolutionReportDTO {

    private String algorithm = "逐朝代加权 K-Means++ + 相邻朝代质心匹配";
    private Integer k;
    private Double beta;
    private Integer totalSites;
    private Long elapsedMs;
    /** 参与分析的朝代序列。 */
    private List<String> dynasties;
    /** 各朝代有效聚类数。 */
    private List<Integer> clusterCounts;
    /** 演化链集合，按遗产点总数降序。 */
    private List<ClusterEvolutionDTO> clusters;
    /** 自动生成的全局演化洞见。 */
    private List<String> insights;
}
