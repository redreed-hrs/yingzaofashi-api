package com.example.yingzaofashiapi.dao;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 地图与聚类使用的遗产点（精简视图）。
 */
@Data
@NoArgsConstructor
public class HeritagePointDTO {
    private Long id;
    private String name;
    private String period;
    private String type;
    private String province;
    private String city;
    private String county;
    private Double lng;
    private Double lat;
    private Integer clusterId;
    private String clusterName;
    /** 保护批次，例如“第一批全国重点文物保护单位”。 */
    private String batch;
}
