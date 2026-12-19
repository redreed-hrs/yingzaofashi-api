package com.example.yingzaofashiapi.controller;

import com.example.yingzaofashiapi.dao.ClusterEvolutionDTO;
import com.example.yingzaofashiapi.dao.ClusteringReportDTO;
import com.example.yingzaofashiapi.dao.EvolutionReportDTO;
import com.example.yingzaofashiapi.dao.HeritageDetailDTO;
import com.example.yingzaofashiapi.dao.HeritagePointDTO;
import com.example.yingzaofashiapi.service.EnhancedClusteringService;
import com.example.yingzaofashiapi.service.HeritageService;
import com.example.yingzaofashiapi.service.TemporalClusteringService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 营造法式与遗产数据接口。
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping("/api")
@RequiredArgsConstructor
public class YingZaoController {

    private final HeritageService heritageService;
    private final EnhancedClusteringService enhancedClusteringService;
    private final TemporalClusteringService temporalClusteringService;

    // ---------- 遗产时空数据 ----------

    /** 全量遗产点 + 所属聚类（地图聚类视图）。 */
    @GetMapping("/heritage/enhanced-clusters")
    public List<HeritagePointDTO> getEnhancedClusters(@RequestParam(defaultValue = "-1") int k) {
        return enhancedClusteringService.getHeritagePointsWithEnhancedCluster(k);
    }

    /** 聚类分析报告：特征权重、轮廓系数、DBI、聚类画像。 */
    @GetMapping("/heritage/clusters")
    public ClusteringReportDTO getClusteringReport(@RequestParam(defaultValue = "-1") int k) {
        return enhancedClusteringService.getReport(k);
    }

    /** 时空演化报告：逐朝代聚类 + 跨朝代演化链。 */
    @GetMapping("/heritage/cluster-evolution")
    public List<ClusterEvolutionDTO> getClusterEvolution(@RequestParam(defaultValue = "-1") int k) {
        EvolutionReportDTO report = temporalClusteringService.getClusterEvolution(k);
        return report.getClusters();
    }

    /** 时空演化完整报告（含洞见与各朝代聚类数）。 */
    @GetMapping("/heritage/evolution")
    public EvolutionReportDTO getEvolution(@RequestParam(defaultValue = "-1") int k) {
        return temporalClusteringService.getClusterEvolution(k);
    }

    /** 按朝代查询遗产点（地图朝代视图）。 */
    @GetMapping("/heritage/by-period")
    public List<HeritagePointDTO> getHeritageByPeriod(@RequestParam String period) {
        return heritageService.findPointsByPeriod(period);
    }

    /** 某省遗产清单（省份明细弹窗）。 */
    @GetMapping("/heritage/detail/by-province")
    public List<HeritageDetailDTO> getHeritageDetailByProvince(@RequestParam String province) {
        return heritageService.findDetailByProvince(province);
    }

    /** 全国遗产清单（全国查询弹窗使用）。 */
    @GetMapping("/heritage/detail/all")
    public List<HeritageDetailDTO> getAllHeritageDetails() {
        return heritageService.findAllDetails();
    }
}
