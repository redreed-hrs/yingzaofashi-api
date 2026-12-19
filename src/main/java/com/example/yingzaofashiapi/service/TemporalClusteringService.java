package com.example.yingzaofashiapi.service;

import com.example.yingzaofashiapi.clustering.FeatureSpace;
import com.example.yingzaofashiapi.clustering.WeightedKMeans;
import com.example.yingzaofashiapi.dao.ClusterEvolutionDTO;
import com.example.yingzaofashiapi.dao.DynastySnapshot;
import com.example.yingzaofashiapi.dao.EvolutionReportDTO;
import com.example.yingzaofashiapi.dao.HeritagePointDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;

/**
 * 时空演化分析服务（论文时间维度核心）。
 *
 * <p>思路：把“时空聚类”拆成两步——
 * <ol>
 *   <li><b>逐朝代空间聚类</b>：对每个朝代（按遗产起始时代归档）的点集单独执行加权 K-Means++，
 *       得到该朝代的空间聚集单元；</li>
 *   <li><b>跨朝代链式关联</b>：把相邻朝代质心距离小于阈值的簇串成“演化链”，
 *       并据此判定兴起、迁移、衰退、断续等演化形态。</li>
 * </ol>
 * 相比只在二维经纬度上做 K-Means，这里复用了 12 维时空特征，
 * 使“同一地点、不同营造类型”的簇不会因坐标重合而被错误合并。
 */
@Service
@RequiredArgsConstructor
public class TemporalClusteringService {

    private static final double BETA = 3.0;
    private static final int MAX_ITER = 80;
    private static final int MIN_POINTS = 6;
    private static final int DEFAULT_K = 4;
    /** 跨朝代匹配的最大质心位移（公里）。 */
    private static final double MATCH_DISTANCE_KM = 500;
    /** 允许的最大中断代数（超过则视为新链）。 */
    private static final int MAX_GAP_ERAS = 2;
    /** 判定“空间迁移”的最小累计位移（公里）。 */
    private static final double MIGRATION_KM = 400;

    private final HeritageService heritageService;
    private final BudgetService budgetService;
    private final Map<Integer, EvolutionReportDTO> cache = new ConcurrentHashMap<>();

    public EvolutionReportDTO getClusterEvolution(int k) {
        int effectiveK = k <= 0 ? DEFAULT_K : Math.max(2, Math.min(6, k));
        return cache.computeIfAbsent(effectiveK, this::compute);
    }

    private EvolutionReportDTO compute(int k) {
        long started = System.currentTimeMillis();
        List<HeritagePointDTO> all = heritageService.getAllHeritagePoints();
        String[] eras = FeatureSpace.eraNames();

        Map<Integer, List<HeritagePointDTO>> buckets = new LinkedHashMap<>();
        for (HeritagePointDTO p : all) {
            buckets.computeIfAbsent(FeatureSpace.eraIndex(p.getPeriod()), key -> new ArrayList<>()).add(p);
        }

        ToIntFunction<String> budget = province -> budgetService.getBudgetForProvince(province, 2025);
        List<Chain> chains = new ArrayList<>();
        List<String> activeEras = new ArrayList<>();
        List<Integer> clusterCounts = new ArrayList<>();

        for (int era = 0; era < eras.length; era++) {
            List<HeritagePointDTO> points = buckets.get(era);
            if (points == null || points.size() < MIN_POINTS) continue;

            int eraK = Math.max(1, Math.min(k, points.size() / 25));
            List<double[]> vectors = WeightedKMeans.standardize(FeatureSpace.buildAll(points, budget));
            WeightedKMeans.Result result = WeightedKMeans.fit(
                    vectors, eraK, BETA, 97L + era, MAX_ITER);

            Map<Integer, List<HeritagePointDTO>> byLabel = new LinkedHashMap<>();
            for (int i = 0; i < points.size(); i++) {
                byLabel.computeIfAbsent(result.labels[i], key -> new ArrayList<>()).add(points.get(i));
            }
            List<PeriodCluster> clusters = new ArrayList<>();
            for (List<HeritagePointDTO> members : byLabel.values()) {
                clusters.add(new PeriodCluster(era, members));
            }

            matchAndExtend(chains, clusters);
            activeEras.add(eras[era]);
            clusterCounts.add(clusters.size());
        }

        for (int i = 0; i < chains.size(); i++) {
            chains.get(i).chainId = i;
        }

        List<ClusterEvolutionDTO> evolutions = new ArrayList<>();
        Map<String, Integer> nameCount = new HashMap<>();
        for (Chain chain : chains) {
            ClusterEvolutionDTO dto = toDto(chain);
            int count = nameCount.merge(dto.getClusterName(), 1, Integer::sum);
            if (count > 1) dto.setClusterName(dto.getClusterName() + "-" + count);
            evolutions.add(dto);
        }
        evolutions.sort(Comparator.comparingInt(ClusterEvolutionDTO::getTotalSites).reversed());

        EvolutionReportDTO report = new EvolutionReportDTO();
        report.setK(k);
        report.setBeta(BETA);
        report.setTotalSites(all.size());
        report.setDynasties(activeEras);
        report.setClusterCounts(clusterCounts);
        report.setClusters(evolutions);
        report.setInsights(insights(evolutions, activeEras));
        report.setElapsedMs(System.currentTimeMillis() - started);
        return report;
    }

    /**
     * 贪心匹配：按质心距离从小到大，把当前朝代的簇接到时间上可延续、类型相近、且尚未被占用的演化链上。
     */
    private void matchAndExtend(List<Chain> chains, List<PeriodCluster> clusters) {
        int era = clusters.get(0).era;
        List<Match> matches = new ArrayList<>();
        for (int c = 0; c < clusters.size(); c++) {
            PeriodCluster cluster = clusters.get(c);
            for (int h = 0; h < chains.size(); h++) {
                Chain chain = chains.get(h);
                int gap = era - chain.lastEra;
                if (gap <= 0 || gap > MAX_GAP_ERAS + 1) continue;
                if (!compatible(chain, cluster)) continue;
                double distance = EnhancedClusteringService.distanceKm(chain.center, cluster.center);
                if (distance > MATCH_DISTANCE_KM) continue;
                matches.add(new Match(c, h, distance));
            }
        }
        matches.sort(Comparator.comparingDouble(m -> m.distance));

        boolean[] clusterUsed = new boolean[clusters.size()];
        boolean[] chainUsed = new boolean[chains.size()];
        for (Match match : matches) {
            if (clusterUsed[match.cluster] || chainUsed[match.chain]) continue;
            clusterUsed[match.cluster] = true;
            chainUsed[match.chain] = true;
            chains.get(match.chain).extend(clusters.get(match.cluster));
        }
        for (int c = 0; c < clusters.size(); c++) {
            if (clusterUsed[c]) continue;
            Chain chain = new Chain(-1);
            chain.extend(clusters.get(c));
            chains.add(chain);
        }
    }

    /** 仅当主导文物类型一致或一方为“其他”时，才允许跨朝代延续。 */
    private boolean compatible(Chain chain, PeriodCluster cluster) {
        String previous = chain.snapshots.get(chain.snapshots.size() - 1).getDominantType();
        if (previous == null || cluster.dominantType == null) return true;
        if ("其他".equals(previous) || "其他".equals(cluster.dominantType)) return true;
        return previous.equals(cluster.dominantType);
    }

    private ClusterEvolutionDTO toDto(Chain chain) {
        ClusterEvolutionDTO dto = new ClusterEvolutionDTO();
        dto.setClusterId(chain.chainId);
        dto.setDynastySnapshots(chain.snapshots);
        dto.setTotalSites(chain.members.size());
        dto.setMigrationKm(round(chain.migrationKm));

        String first = chain.snapshots.get(0).getDynasty();
        String last = chain.snapshots.get(chain.snapshots.size() - 1).getDynasty();
        dto.setSpan(chain.snapshots.size() == 1 ? first : first + " → " + last);

        Map<String, Integer> functions = new HashMap<>();
        Map<String, Integer> types = new HashMap<>();
        Map<String, Integer> provinces = new HashMap<>();
        for (HeritagePointDTO p : chain.members) {
            bump(functions, FeatureSpace.functionName(p.getName(), p.getType()));
            bump(types, FeatureSpace.mainTypeName(p.getType()));
            bump(provinces, FeatureSpace.shortProvince(p.getProvince()));
        }
        String function = top(functions, "综合");
        dto.setDominantType(top(types, "其他"));
        dto.setProvinces(topN(provinces, 3));
        List<String> topProvinces = topN(provinces, 1);
        String place = topProvinces.isEmpty() ? "全国" : topProvinces.get(0);
        dto.setClusterName(place + function + "聚集区");
        dto.setTrend(trend(chain));
        dto.setNote(note(chain, dto, provinces));
        return dto;
    }

    /** 演化形态判定。 */
    private String trend(Chain chain) {
        if (chain.snapshots.size() == 1) return "单代聚集";
        if (chain.migrationKm >= MIGRATION_KM) return "空间迁移";
        int gaps = 0;
        for (int i = 1; i < chain.snapshots.size(); i++) {
            int prev = eraIndexOf(chain.snapshots.get(i - 1).getDynasty());
            int cur = eraIndexOf(chain.snapshots.get(i).getDynasty());
            if (cur - prev > 1) gaps++;
        }
        if (gaps > 0) return "断续延续";
        int first = chain.snapshots.get(0).getMemberCount();
        int last = chain.snapshots.get(chain.snapshots.size() - 1).getMemberCount();
        if (last >= Math.max(2, first * 1.3)) return "兴起";
        if (last <= Math.max(1, first * 0.6)) return "衰退";
        return "平稳延续";
    }

    private String note(Chain chain, ClusterEvolutionDTO dto, Map<String, Integer> provinces) {
        StringBuilder sb = new StringBuilder();
        sb.append(dto.getSpan()).append("，共 ").append(chain.members.size()).append(" 处遗产点");
        if (chain.snapshots.size() > 1) {
            DynastySnapshot head = chain.snapshots.get(0);
            DynastySnapshot tail = chain.snapshots.get(chain.snapshots.size() - 1);
            sb.append("；经历 ").append(chain.snapshots.size()).append(" 个朝代快照，聚集中心由 ")
                    .append(head.getCenterLng()).append("°E,").append(head.getCenterLat()).append("°N 移至 ")
                    .append(tail.getCenterLng()).append("°E,").append(tail.getCenterLat()).append("°N")
                    .append("，累计迁移约 ").append(Math.round(chain.migrationKm)).append(" 公里");
        }
        List<String> topProvinces = topN(provinces, 2);
        if (!topProvinces.isEmpty()) {
            sb.append("；主要分布于").append(String.join("、", topProvinces));
        }
        sb.append("。");
        return sb.toString();
    }

    private List<String> insights(List<ClusterEvolutionDTO> evolutions, List<String> eras) {
        List<String> insights = new ArrayList<>();
        if (evolutions.isEmpty()) {
            return Collections.singletonList("当前数据量不足，暂无法形成稳定的演化链。");
        }
        Set<String> used = new HashSet<>();

        ClusterEvolutionDTO longest = evolutions.stream()
                .max(Comparator.comparingInt(e -> e.getDynastySnapshots().size())).orElse(evolutions.get(0));
        used.add(longest.getClusterName());
        insights.add("延续朝代最多的聚集区为「" + longest.getClusterName() + "」，跨 " + longest.getSpan()
                + " 共 " + longest.getDynastySnapshots().size() + " 个朝代快照。");

        List<ClusterEvolutionDTO> rest = new ArrayList<>();
        for (ClusterEvolutionDTO evolution : evolutions) {
            if (!used.contains(evolution.getClusterName())) rest.add(evolution);
        }
        ClusterEvolutionDTO largest = rest.isEmpty() ? longest : rest.get(0);
        boolean largestIsNotOverall = !largest.getClusterName().equals(evolutions.get(0).getClusterName());
        used.add(largest.getClusterName());
        double share = largest.getTotalSites() * 100.0 / Math.max(1, sumSites(evolutions));
        insights.add((largestIsNotOverall ? "其余聚集区中规模最大的" : "规模最大的聚集区")
                + "为「" + largest.getClusterName() + "」，合计 " + largest.getTotalSites()
                + " 处，占演化样本的 " + Math.round(share * 10) / 10.0 + "%。");

        ClusterEvolutionDTO moved = rest.stream()
                .filter(e -> "空间迁移".equals(e.getTrend()))
                .max(Comparator.comparingDouble(ClusterEvolutionDTO::getMigrationKm))
                .orElse(null);
        if (moved != null && !used.contains(moved.getClusterName())) {
            insights.add("空间迁移最显著的是「" + moved.getClusterName() + "」，累计位移约 "
                    + Math.round(moved.getMigrationKm()) + " 公里。");
        }

        Map<String, Integer> trendCount = new HashMap<>();
        for (ClusterEvolutionDTO e : evolutions) bump(trendCount, e.getTrend());
        insights.add("演化形态分布：" + trendSummary(trendCount) + "。");
        if (!eras.isEmpty()) {
            insights.add("分析覆盖 " + eras.size() + " 个朝代（" + eras.get(0) + " — "
                    + eras.get(eras.size() - 1) + "）。");
        }
        return insights;
    }

    private int sumSites(List<ClusterEvolutionDTO> evolutions) {
        int sum = 0;
        for (ClusterEvolutionDTO e : evolutions) sum += e.getTotalSites();
        return sum;
    }

    private String trendSummary(Map<String, Integer> counts) {
        List<String> parts = new ArrayList<>();
        counts.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .forEach(e -> parts.add(e.getKey() + " " + e.getValue() + " 条"));
        return String.join("，", parts);
    }

    private int eraIndexOf(String era) {
        String[] names = FeatureSpace.eraNames();
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(era)) return i;
        }
        return 0;
    }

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

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static final class Match {
        final int cluster;
        final int chain;
        final double distance;

        Match(int cluster, int chain, double distance) {
            this.cluster = cluster;
            this.chain = chain;
            this.distance = distance;
        }
    }

    /** 单个朝代内的空间聚集单元。 */
    private static final class PeriodCluster {
        final int era;
        final List<HeritagePointDTO> members;
        final double[] center;
        final String dominantType;

        PeriodCluster(int era, List<HeritagePointDTO> members) {
            this.era = era;
            this.members = members;
            double lng = 0;
            double lat = 0;
            Map<String, Integer> types = new HashMap<>();
            for (HeritagePointDTO p : members) {
                lng += p.getLng();
                lat += p.getLat();
                bump(types, FeatureSpace.mainTypeName(p.getType()));
            }
            int n = Math.max(1, members.size());
            this.center = new double[]{lng / n, lat / n};
            this.dominantType = top(types, "其他");
        }
    }

    /** 跨朝代演化链。 */
    private static final class Chain {
        int chainId;
        int lastEra = -1;
        double migrationKm;
        double[] center;
        final List<HeritagePointDTO> members = new ArrayList<>();
        final List<DynastySnapshot> snapshots = new ArrayList<>();

        Chain(int chainId) {
            this.chainId = chainId;
        }

        void extend(PeriodCluster cluster) {
            if (center != null) {
                migrationKm += EnhancedClusteringService.distanceKm(center, cluster.center);
            }
            center = cluster.center;
            lastEra = cluster.era;
            members.addAll(cluster.members);

            DynastySnapshot snapshot = new DynastySnapshot();
            snapshot.setDynasty(FeatureSpace.eraNames()[cluster.era]);
            snapshot.setMemberCount(cluster.members.size());
            snapshot.setCenterLng(round(cluster.center[0]));
            snapshot.setCenterLat(round(cluster.center[1]));
            Map<String, Integer> types = new HashMap<>();
            List<String> samples = new ArrayList<>();
            for (HeritagePointDTO p : cluster.members) {
                bump(types, FeatureSpace.mainTypeName(p.getType()));
                if (samples.size() < 3 && p.getName() != null && !samples.contains(p.getName())) {
                    samples.add(p.getName());
                }
            }
            snapshot.setDominantType(top(types, "其他"));
            snapshot.setSampleNames(samples);
            snapshots.add(snapshot);
        }
    }
}
