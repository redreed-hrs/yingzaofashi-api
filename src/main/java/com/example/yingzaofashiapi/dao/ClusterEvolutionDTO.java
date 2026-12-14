package com.example.yingzaofashiapi.dao;

import lombok.Data;

import java.util.List;

/**
 * 一条跨朝代延续的时空聚类链（演化单元）。
 */
@Data
public class ClusterEvolutionDTO {
    /** 演化链编号。 */
    private Integer clusterId;
    /** 演化链名称（以出现最早、规模最大的快照命名）。 */
    private String clusterName;
    /** 演化趋势：兴起 / 平稳延续 / 空间迁移 / 衰退 / 中断。 */
    private String trend;
    /** 生命跨度，例如“唐 → 清”。 */
    private String span;
    /** 链内遗产点总数。 */
    private Integer totalSites;
    /** 链内累计迁移距离（公里）。 */
    private Double migrationKm;
    /** 主导文物类型。 */
    private String dominantType;
    /** 主要省份。 */
    private List<String> provinces;
    /** 各朝代快照（按时间升序）。 */
    private List<DynastySnapshot> dynastySnapshots;
    /** 自动生成的演化解读。 */
    private String note;
}
