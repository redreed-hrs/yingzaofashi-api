package com.example.yingzaofashiapi.service;

import com.example.yingzaofashiapi.clustering.ClusterMetrics;
import com.example.yingzaofashiapi.clustering.FeatureSpace;
import com.example.yingzaofashiapi.clustering.WeightedKMeans;
import com.example.yingzaofashiapi.dao.ClusterProfileDTO;
import com.example.yingzaofashiapi.dao.ClusteringReportDTO;
import com.example.yingzaofashiapi.dao.HeritagePointDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;

/**
 * 分层空间约束的加权 K-Means++ 聚类服务（论文空间维度核心）。
 *
 * <p>为什么先分层再聚类：全国 5000 余处遗产点若直接聚类，容易产生跨越千里的“虚假同质簇”。
 * 因此先按省级行政区划归并为 8 个营造文化大区（华北、东北、华东、华中、华南、西南、西北、青藏），
 * 各区内部独立执行加权 K-Means++，既保证聚类结果的方位语义可解释，又避免了跨区域混合。
 *
 * <p>聚类完成后输出三类结果：
 * <ol>
 *   <li>每个遗产点所属的簇（供三维地图着色）；</li>
 *   <li>每个簇的画像（质心、半径、主导类型/时代/功能、代表遗产点）；</li>
 *   <li>算法级报告（12 维特征权重、轮廓系数、DBI、簇内平方和），可直接用于论文实验章节。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class EnhancedClusteringService {

    private static final double BETA = 3.0;
    private static final int MAX_ITER = 100;
    private static final int DEFAULT_K = 18;
    private static final int MIN_K = 8;
    private static final int MAX_K = 24;
    private static final int MIN_POINTS_FOR_METRICS = 6;

    /** 省级行政区 → 营造文化大区。 */
    private static final Map<String, String> PROVINCE_REGION = new HashMap<>();

    static {
        region("华北", "北京市", "天津市", "河北省", "山西省", "内蒙古自治区");
        region("东北", "辽宁省", "吉林省", "黑龙江省");
        region("华东", "上海市", "江苏省", "浙江省", "安徽省", "福建省", "江西省", "山东省", "台湾省");
        region("华中", "河南省", "湖北省", "湖南省");
        region("华南", "广东省", "广西壮族自治区", "海南省", "香港特别行政区", "澳门特别行政区");
        region("西南", "重庆市", "四川省", "贵州省", "云南省");
        region("西北", "陕西省", "甘肃省", "宁夏回族自治区", "新疆维吾尔自治区");
        region("青藏", "西藏自治区", "青海省");
    }

    private final HeritageService heritageService;
    private final BudgetService budgetService;
    private final Map<Integer, Run> cache = new ConcurrentHashMap<>();

    /** 全部遗产点，附带所属聚类名称（地图聚类视图使用）。 */
    public List<HeritagePointDTO> getHeritagePointsWithEnhancedCluster(int k) {
        return run(k).points;
    }

    /** 聚类分析报告（特征权重 + 质量指标 + 聚类画像）。 */
    public ClusteringReportDTO getReport(int k) {
        return run(k).report;
    }

    /** 聚类画像列表，供 AI 解读与前端排行榜使用。 */
    public List<ClusterProfileDTO> getClusterProfiles(int k) {
        return run(k).report.getClusters();
    }

    private Run run(int requestedK) {
        int k = normalizeK(requestedK);
        return cache.computeIfAbsent(k, this::compute);
    }

    private int normalizeK(int k) {
        if (k <= 0) return DEFAULT_K;
        return Math.max(MIN_K, Math.min(MAX_K, k));
    }

    // ======================== 聚类主流程 ========================

    private Run compute(int k) {
        long started = System.currentTimeMillis();
        List<HeritagePointDTO> all = heritageService.getAllHeritagePoints();

        Map<String, List<HeritagePointDTO>> groups = new LinkedHashMap<>();
        for (HeritagePointDTO p : all) {
            groups.computeIfAbsent(regionOf(p.getProvince()), key -> new ArrayList<>()).add(p);
        }

        Map<String, Integer> allocation = allocateBySize(groups, k);
        ToIntFunction<String> budget = province -> budgetService.getBudgetForProvince(province, 2025);

        List<HeritagePointDTO> points = new ArrayList<>(all.size());
        List<ClusterProfileDTO> profiles = new ArrayList<>();
        double[] weightSum = new double[FeatureSpace.DIM];
        double silhouette = 0;
        double dbIndex = 0;
        double inertia = 0;
        int iterations = 0;
        int clusterSeq = 0;
        int weightRuns = 0;
        int metricWeight = 0;

        for (Map.Entry<String, List<HeritagePointDTO>> entry : groups.entrySet()) {
            String region = entry.getKey();
            List<HeritagePointDTO> regionPoints = entry.getValue();
            int regionK = Math.min(allocation.get(region), regionPoints.size());

            List<double[]> vectors = WeightedKMeans.standardize(FeatureSpace.buildAll(regionPoints, budget));
            WeightedKMeans.Result result = WeightedKMeans.fit(
                    vectors, regionK, BETA, seed(region, regionK), MAX_ITER);

            if (regionPoints.size() >= MIN_POINTS_FOR_METRICS && regionK >= 2) {
                int size = regionPoints.size();
                silhouette += ClusterMetrics.silhouette(vectors, result.labels, result.weights) * size;
                dbIndex += ClusterMetrics.daviesBouldin(vectors, result.labels, result.centroids, result.weights) * size;
                inertia += result.inertia;
                iterations += result.iterations;
                metricWeight += size;
            }
            for (int d = 0; d < FeatureSpace.DIM; d++) {
                weightSum[d] += result.weights[d];
            }
            weightRuns++;

            Map<Integer, List<HeritagePointDTO>> byLabel = new LinkedHashMap<>();
            for (int i = 0; i < regionPoints.size(); i++) {
                byLabel.computeIfAbsent(result.labels[i], key -> new ArrayList<>()).add(regionPoints.get(i));
            }
            Map<Integer, String> names = buildClusterNames(byLabel, region);
            for (Map.Entry<Integer, List<HeritagePointDTO>> cluster : byLabel.entrySet()) {
                int clusterId = clusterSeq++;
                String name = names.get(cluster.getKey());
                for (HeritagePointDTO p : cluster.getValue()) {
                    p.setClusterId(clusterId);
                    p.setClusterName(name);
                    points.add(p);
                }
                profiles.add(profile(clusterId, name, region, cluster.getValue(), all.size()));
            }
        }

        profiles.sort(Comparator.comparingInt(ClusterProfileDTO::getSize).reversed());

        ClusteringReportDTO report = new ClusteringReportDTO();
        report.setK(k);
        report.setBeta(BETA);
        report.setTotalPoints(all.size());
        report.setRegionCount(groups.size());
        report.setDimensions(Arrays.asList(FeatureSpace.FEATURE_NAMES.clone()));
        report.setFeatureWeights(featureWeights(weightSum, weightRuns));
        ClusteringReportDTO.Metrics metrics = new ClusteringReportDTO.Metrics();
        metrics.setSilhouette(round(metricWeight == 0 ? 0 : silhouette / metricWeight));
        metrics.setDaviesBouldin(round(metricWeight == 0 ? 0 : dbIndex / metricWeight));
        metrics.setInertia(round(inertia));
        metrics.setIterations(iterations);
        report.setMetrics(metrics);
        report.setClusters(profiles);
        report.setElapsedMs(System.currentTimeMillis() - started);
        return new Run(points, report);
    }

    /** 归一化并排序后的特征权重，便于论文解释“哪些维度真正驱动了聚类”。 */
    private List<ClusteringReportDTO.FeatureWeight> featureWeights(double[] sum, int runs) {
        double[] weights = new double[sum.length];
        for (int i = 0; i < sum.length; i++) {
            weights[i] = sum[i] / Math.max(runs, 1);
        }
        double[] normalized = WeightedKMeans.normalized(weights);
        List<ClusteringReportDTO.FeatureWeight> list = new ArrayList<>();
        for (int i = 0; i < normalized.length; i++) {
            list.add(new ClusteringReportDTO.FeatureWeight(FeatureSpace.FEATURE_NAMES[i], round(normalized[i])));
        }
        list.sort(Comparator.comparingDouble(ClusteringReportDTO.FeatureWeight::getWeight).reversed());
        return list;
    }

    // ======================== 区域划分与簇数分配 ========================

    private static void region(String region, String... provinces) {
        for (String province : provinces) {
            PROVINCE_REGION.put(province, region);
        }
    }

    private static String regionOf(String province) {
        if (province == null) return "其他";
        return PROVINCE_REGION.getOrDefault(province.trim(), "其他");
    }

    /**
     * 按各区域遗产规模成比例分配簇数；严格保证总簇数 = k，且每区域至少 1 个。
     * 每轮把下一个簇分给“当前平均簇规模最大”的区域（边际收益最大），
     * 从而避免四舍五入导致“目标 k”与实际簇数不一致。
     */
    private Map<String, Integer> allocateBySize(Map<String, List<HeritagePointDTO>> groups, int k) {
        Map<String, Integer> allocation = new LinkedHashMap<>();
        if (groups.isEmpty()) return allocation;

        for (String region : groups.keySet()) allocation.put(region, 1);
        int assigned = groups.size();
        while (assigned < k) {
            Map.Entry<String, List<HeritagePointDTO>> chosen = null;
            double bestScore = -1;
            for (Map.Entry<String, List<HeritagePointDTO>> e : groups.entrySet()) {
                int clusters = allocation.get(e.getKey());
                if (clusters >= e.getValue().size()) continue;
                double score = e.getValue().size() / (double) clusters;
                if (score > bestScore) {
                    bestScore = score;
                    chosen = e;
                }
            }
            if (chosen == null) break;
            allocation.put(chosen.getKey(), allocation.get(chosen.getKey()) + 1);
            assigned++;
        }
        return allocation;
    }

    private long seed(String region, int k) {
        return Math.abs((long) (region + "#" + k).hashCode()) + 1;
    }

    // ======================== 聚类画像 ========================

    private ClusterProfileDTO profile(int id, String name, String region,
                                      List<HeritagePointDTO> members, int total) {
        ClusterProfileDTO profile = new ClusterProfileDTO();
        profile.setClusterId(id);
        profile.setClusterName(name);
        profile.setRegion(region);
        profile.setSize(members.size());
        profile.setShare(round(total == 0 ? 0 : members.size() * 100.0 / total));

        double[] center = geoCenter(members);
        profile.setCenterLng(round(center[0]));
        profile.setCenterLat(round(center[1]));

        double radius = 0;
        for (HeritagePointDTO p : members) {
            radius = Math.max(radius, distanceKm(center, new double[]{p.getLng(), p.getLat()}));
        }
        profile.setRadiusKm(round(radius));

        Map<String, Integer> types = new HashMap<>();
        Map<String, Integer> eras = new HashMap<>();
        Map<String, Integer> functions = new HashMap<>();
        Map<String, Integer> provinces = new HashMap<>();
        int worldHeritage = 0;
        for (HeritagePointDTO p : members) {
            bump(types, FeatureSpace.mainTypeName(p.getType()));
            bump(eras, eraLabel(p.getPeriod()));
            bump(functions, FeatureSpace.functionName(p.getName(), p.getType()));
            bump(provinces, FeatureSpace.shortProvince(p.getProvince()));
            if (FeatureSpace.worldHeritage(p.getName())) worldHeritage++;
        }
        List<Map.Entry<String, Integer>> eraEntries = new ArrayList<>(eras.entrySet());
        eraEntries.sort((a, b) -> {
            int byCount = Integer.compare(b.getValue(), a.getValue());
            return byCount != 0 ? byCount : Integer.compare(eraOrder(a.getKey()), eraOrder(b.getKey()));
        });
        List<ClusterProfileDTO.EraCount> eraDistribution = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : eraEntries) {
            eraDistribution.add(new ClusterProfileDTO.EraCount(entry.getKey(), entry.getValue()));
        }
        profile.setDominantType(top(types, "其他"));
        profile.setDominantEra(eraDistribution.isEmpty() ? "年代未知" : eraDistribution.get(0).getName());
        profile.setEraDistribution(eraDistribution);
        profile.setDominantFunction(top(functions, "其他"));
        profile.setProvinces(topN(provinces, 3));
        profile.setWorldHeritageCount(worldHeritage);
        // 代表点优先：主导类型一致 → 世界遗产关联 → 保护批次更早 → 名称，避免随机取到不具代表性的点。
        List<HeritagePointDTO> ordered = new ArrayList<>(members);
        ordered.sort(Comparator
                .comparingInt((HeritagePointDTO p) ->
                        FeatureSpace.mainTypeName(p.getType()).equals(profile.getDominantType()) ? 0 : 1)
                .thenComparingInt(p -> FeatureSpace.worldHeritage(p.getName()) ? 0 : 1)
                .thenComparingInt(p -> batchOrder(p.getBatch()))
                .thenComparing(p -> p.getName() == null ? "" : p.getName()));
        List<String> samples = new ArrayList<>();
        for (HeritagePointDTO p : ordered) {
            if (samples.size() >= 3) break;
            if (p.getName() != null && !samples.contains(p.getName())) samples.add(p.getName());
        }
        profile.setSamples(samples);
        return profile;
    }

    private String eraLabel(String period) {
        FeatureSpace.EraSpan span = FeatureSpace.parseEra(period);
        return span.label();
    }

    private int eraOrder(String era) {
        if (era == null) return Integer.MAX_VALUE;
        String[] names = FeatureSpace.eraNames();
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(era)) return i;
        }
        return Integer.MAX_VALUE;
    }

    // ======================== 语义命名 ========================

    private Map<Integer, String> buildClusterNames(Map<Integer, List<HeritagePointDTO>> byLabel, String region) {
        List<Map.Entry<Integer, List<HeritagePointDTO>>> ordered = new ArrayList<>(byLabel.entrySet());
        ordered.sort((a, b) -> b.getValue().size() - a.getValue().size());
        Map<Integer, String> names = new LinkedHashMap<>();
        Map<String, Integer> used = new HashMap<>();
        for (Map.Entry<Integer, List<HeritagePointDTO>> e : ordered) {
            String base = region + "-" + styleSuffix(e.getValue(), region);
            int count = used.merge(base, 1, Integer::sum);
            names.put(e.getKey(), count == 1 ? base : base + "-" + count);
        }
        return names;
    }

    /** 依据簇内遗产的类型、名称关键词与所在区域，推断营造风格标签。 */
    private String styleSuffix(List<HeritagePointDTO> group, String region) {
        int total = group.size();
        Map<String, Integer> types = new HashMap<>();
        Map<String, Integer> keywords = new HashMap<>();
        int caves = 0;
        for (HeritagePointDTO p : group) {
            bump(types, FeatureSpace.mainTypeName(p.getType()));
            String name = p.getName() == null ? "" : p.getName();
            if (name.contains("窑址") || name.contains("瓷窑")) bump(keywords, "古窑");
            if (name.contains("书院") || name.contains("文庙") || name.contains("贡院") || name.contains("藏书楼")) bump(keywords, "文教");
            if (name.contains("会馆") || name.contains("商会")) bump(keywords, "会馆");
            if (name.contains("长城") || name.contains("关") || name.contains("烽燧")) bump(keywords, "军事");
            if (name.contains("运河") || name.contains("闸") || name.contains("堰") || name.contains("堤")) bump(keywords, "水利");
            if (name.contains("窟")) caves++;
        }
        if (ratio(keywords, "古窑", total) > 0.3) return "古窑遗址";
        if (ratio(keywords, "文教", total) > 0.3) return "文教建筑";
        if (ratio(keywords, "会馆", total) > 0.3) return "商帮会馆";
        if (ratio(keywords, "军事", total) > 0.3) return "军事防御";
        if (ratio(keywords, "水利", total) > 0.3) return "水利工程";
        if (caves * 2 > total) return "青藏".equals(region) ? "高原石窟" : "石窟艺术";

        String main = top(types, "");
        switch (region) {
            case "华北":
                if ("古建筑".equals(main)) return "官式建筑";
                if ("古遗址".equals(main)) return "史前遗址";
                if ("古墓葬".equals(main)) return "帝陵王陵";
                break;
            case "华东":
                if ("古建筑".equals(main)) return "江南水乡";
                if ("古遗址".equals(main)) return "史前遗址";
                break;
            case "华中":
                if ("古建筑".equals(main)) return "中原官式";
                break;
            case "华南":
                if ("古建筑".equals(main)) return "岭南建筑";
                break;
            case "西南":
                if ("古建筑".equals(main)) return "西南民族建筑";
                break;
            case "西北":
                if ("古遗址".equals(main)) return "西北古遗址";
                if ("古建筑".equals(main)) return "西北古建";
                break;
            case "青藏":
                if ("古建筑".equals(main)) return "高原藏建";
                break;
            case "东北":
                if ("古建筑".equals(main)) return "东北古建";
                break;
            default:
                break;
        }
        if ("古遗址".equals(main)) return "古遗址";
        if ("古墓葬".equals(main)) return "古墓葬";
        if ("古建筑".equals(main)) return "古建筑";
        if ("石窟寺及石刻".equals(main)) return "石窟石刻";
        if ("近现代重要史迹及代表性建筑".equals(main)) return "近现代史迹";
        return "综合遗产";
    }

    // ======================== 通用工具 ========================

    private static void bump(Map<String, Integer> map, String key) {
        if (key == null || key.isEmpty()) return;
        map.merge(key, 1, Integer::sum);
    }

    private static String top(Map<String, Integer> map, String fallback) {
        String best = fallback;
        int max = 0;
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            if (e.getValue() > max) {
                max = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    private static List<String> topN(Map<String, Integer> map, int n) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(map.entrySet());
        entries.sort((a, b) -> b.getValue() - a.getValue());
        List<String> result = new ArrayList<>();
        for (int i = 0; i < Math.min(n, entries.size()); i++) {
            result.add(entries.get(i).getKey());
        }
        return result;
    }

    private static double ratio(Map<String, Integer> map, String key, int total) {
        return total == 0 ? 0 : map.getOrDefault(key, 0) / (double) total;
    }

    private static double[] geoCenter(List<HeritagePointDTO> points) {
        double lng = 0;
        double lat = 0;
        for (HeritagePointDTO p : points) {
            lng += p.getLng();
            lat += p.getLat();
        }
        int n = Math.max(points.size(), 1);
        return new double[]{lng / n, lat / n};
    }

    /** Haversine 球面距离（公里）。 */
    public static double distanceKm(double[] a, double[] b) {
        double earthRadius = 6371.0;
        double dLat = Math.toRadians(b[1] - a[1]);
        double dLng = Math.toRadians(b[0] - a[0]);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(a[1])) * Math.cos(Math.toRadians(b[1]))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * earthRadius * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static int batchOrder(String batch) {
        if (batch == null) return 99;
        String[] cn = {"一", "二", "三", "四", "五", "六", "七", "八"};
        for (int i = 0; i < cn.length; i++) {
            if (batch.contains("第" + cn[i] + "批")) return i + 1;
        }
        return 99;
    }

    /** 一次聚类计算的完整结果（点 + 报告）。 */
    private static final class Run {
        final List<HeritagePointDTO> points;
        final ClusteringReportDTO report;

        Run(List<HeritagePointDTO> points, ClusteringReportDTO report) {
            this.points = points;
            this.report = report;
        }
    }
}
