package com.example.yingzaofashiapi.entity;

import lombok.Data;
import javax.persistence.*;

/**
 * 全国重点文物保护单位（古建筑遗产时空数据集）。
 * 经纬度在源库中为 text 类型，这里同样按文本映射，由服务层做容错解析。
 */
@Data
@Entity
@Table(name = "heritage")
public class Heritage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String name;
    /** 时代（中文），例如“唐”“唐至宋”“1841年”。 */
    private String period;
    /** 文物类型（中文）。 */
    private String type;
    private String province;
    private String city;
    private String county;
    private String longitude;
    private String latitude;
    /** 保护批次，例如“第一批”。 */
    private String batch;
}
