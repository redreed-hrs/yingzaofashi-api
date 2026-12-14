package com.example.yingzaofashiapi.dao;

import lombok.Data;

import java.util.List;

/**
 * 单个聚类的画像（用于地图图例、聚类排行榜与 AI 解读）。
 */
@Data
public class ClusterProfileDTO {
    /** 簇编号（全局唯一，命名规则：区域序号 或 演化链编号）。 */
    private Integer clusterId;
    /** 语义化聚类名称，例如“华北-官式建筑”。 */
    private String clusterName;
    /** 所属地理分区（分层空间约束的分层结果）。 */
    private String region;
    /** 成员数量。 */
    private Integer size;
    /** 占全量样本比例（%）。 */
    private Double share;
    /** 质心经度。 */
    private Double centerLng;
    /** 质心纬度。 */
    private Double centerLat;
    /** 簇内最大半径（公里）。 */
    private Double radiusKm;
    /** 主导文物类型。 */
    private String dominantType;
    /** 主导时代。 */
    private String dominantEra;
    /** 主导功能属性。 */
    private String dominantFunction;
    /** 主要分布省份（最多 3 个）。 */
    private List<String> provinces;
    /** 代表遗产点（最多 3 处）。 */
    private List<String> samples;
    /** 簇内世界遗产数量。 */
    private Integer worldHeritageCount;
}
