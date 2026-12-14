package com.example.yingzaofashiapi.dao;

import lombok.Data;

import java.util.List;

/**
 * 某一聚类在某一朝代的空间快照。
 */
@Data
public class DynastySnapshot {
    /** 朝代名称。 */
    private String dynasty;
    /** 该朝代内属于此聚类的遗产数量。 */
    private Integer memberCount;
    /** 快照质心经度。 */
    private Double centerLng;
    /** 快照质心纬度。 */
    private Double centerLat;
    /** 该快照的主导文物类型。 */
    private String dominantType;
    /** 代表遗产点（最多 3 处）。 */
    private List<String> sampleNames;
}
