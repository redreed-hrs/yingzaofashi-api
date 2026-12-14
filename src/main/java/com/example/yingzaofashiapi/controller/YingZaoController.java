package com.example.yingzaofashiapi.controller;

import com.example.yingzaofashiapi.dao.ChapterWithCountDTO;
import com.example.yingzaofashiapi.dao.ClusterEvolutionDTO;
import com.example.yingzaofashiapi.dao.ClusteringReportDTO;
import com.example.yingzaofashiapi.dao.EvolutionReportDTO;
import com.example.yingzaofashiapi.dao.HeritageDetailDTO;
import com.example.yingzaofashiapi.dao.HeritagePointDTO;
import com.example.yingzaofashiapi.dao.MessageDTO;
import com.example.yingzaofashiapi.entity.Section;
import com.example.yingzaofashiapi.service.ChapterService;
import com.example.yingzaofashiapi.service.EnhancedClusteringService;
import com.example.yingzaofashiapi.service.HeritageService;
import com.example.yingzaofashiapi.service.MessageService;
import com.example.yingzaofashiapi.service.SectionService;
import com.example.yingzaofashiapi.service.TemporalClusteringService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

    private final ChapterService chapterService;
    private final SectionService sectionService;
    private final HeritageService heritageService;
    private final EnhancedClusteringService enhancedClusteringService;
    private final TemporalClusteringService temporalClusteringService;
    private final MessageService messageService;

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

    // ---------- 《营造法式》数字阅读 ----------

    @GetMapping("/chapters")
    public List<ChapterWithCountDTO> getChapters() {
        return chapterService.getChaptersWithCountByBookId(1L);
    }

    @GetMapping("/sections/{chapterId}")
    public List<Section> getSections(@PathVariable Long chapterId) {
        return sectionService.getSectionsByChapterId(chapterId);
    }

    // ---------- 留言 ----------

    @GetMapping("/messages/recent")
    public List<MessageDTO> getRecentMessages(@RequestParam(defaultValue = "50") int limit) {
        return messageService.getRecentMessages(limit);
    }

    @PostMapping("/messages")
    public MessageDTO postMessage(@RequestParam String nickname, @RequestParam String content) {
        return messageService.saveMessage(nickname, content);
    }
}
