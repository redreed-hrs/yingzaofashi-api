package com.example.yingzaofashiapi.service;

import com.example.yingzaofashiapi.clustering.FeatureSpace;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 遗产统计口径服务。
 *
 * <p>仪表盘的“省份排名”“朝代分布”使用数据源汇总文件（与前端图表完全一致），
 * AI 助手同样读取这份汇总，避免出现“AI 说唐 351 处、图表却显示 294 处”的口径冲突。
 * 聚类与地图仍使用数据库明细；统计数据与数据库同一批 1911 年及以前的国保记录。
 */
@Slf4j
@Service
public class StatisticsService {

    private Map<String, Integer> provinceCounts = Collections.emptyMap();
    private Map<String, Integer> dynastyCounts = Collections.emptyMap();

    @PostConstruct
    public void init() {
        provinceCounts = load("officialHeritageCounts.json", false);
        dynastyCounts = load("dynastyData.json", true);
        log.info("统计口径加载完成：{} 个省级行政区、{} 个朝代分组",
                provinceCounts.size(), dynastyCounts.size());
    }

    private Map<String, Integer> load(String resource, boolean sortByEra) {
        try (InputStream is = new ClassPathResource(resource).getInputStream()) {
            Map<String, Integer> raw = new ObjectMapper()
                    .readValue(is, new TypeReference<Map<String, Integer>>() {
                    });
            if (!sortByEra) return sorted(raw);
            List<String> eras = new ArrayList<>();
            Collections.addAll(eras, FeatureSpace.eraNames());
            Map<String, Integer> ordered = new LinkedHashMap<>();
            for (String era : eras) {
                Integer value = raw.get(era);
                if (value != null) ordered.put(era, value);
            }
            raw.forEach(ordered::putIfAbsent);
            return ordered;
        } catch (Exception e) {
            log.error("加载统计文件 {} 失败：{}", resource, e.getMessage());
            return Collections.emptyMap();
        }
    }

    /** 省份遗产数量（简称 → 数量），按数量降序。 */
    public Map<String, Integer> getProvinceCounts() {
        return provinceCounts;
    }

    /** 各朝代遗产数量（按起始时代归档，每个遗产点只计一次）。 */
    public Map<String, Integer> getDynastyCounts() {
        return dynastyCounts;
    }

    private static Map<String, Integer> sorted(Map<String, Integer> source) {
        return source.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), e.getValue()), Map::putAll);
    }
}
