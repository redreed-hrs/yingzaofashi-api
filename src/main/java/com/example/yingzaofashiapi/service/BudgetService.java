package com.example.yingzaofashiapi.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.io.InputStream;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 文物保护财政投入服务（数据源：财政部《国家文物保护资金预算表》，2020—2025）。
 *
 * <p>预算文件按“省 + 计划单列市”分行列示，这里统一折算到省级口径，
 * 以匹配遗产数据中的省级行政区名称。
 */
@Slf4j
@Service
public class BudgetService {

    private static final String[] PROVINCE_SUFFIX = {"维吾尔自治区", "壮族自治区", "回族自治区",
            "自治区", "特别行政区", "省", "市"};

    /** 计划单列市 / 兵团折算到所属省级行政区。 */
    private static final Map<String, String> CITY_TO_PROVINCE = new HashMap<>();

    static {
        CITY_TO_PROVINCE.put("大连", "辽宁");
        CITY_TO_PROVINCE.put("宁波", "浙江");
        CITY_TO_PROVINCE.put("厦门", "福建");
        CITY_TO_PROVINCE.put("青岛", "山东");
        CITY_TO_PROVINCE.put("深圳", "广东");
        CITY_TO_PROVINCE.put("新疆生产建设兵团", "新疆");
    }

    /** 年份 → 省份简称 → 预算（万元）。 */
    private final Map<Integer, Map<String, Integer>> yearBudget = new TreeMap<>();

    @PostConstruct
    public void init() {
        try (InputStream is = new ClassPathResource("yearlyBudgetData.json").getInputStream()) {
            Map<String, Map<String, Integer>> raw = new ObjectMapper()
                    .readValue(is, new TypeReference<Map<String, Map<String, Integer>>>() {
                    });
            for (Map.Entry<String, Map<String, Integer>> yearEntry : raw.entrySet()) {
                int year = Integer.parseInt(yearEntry.getKey().trim());
                Map<String, Integer> totals = new HashMap<>();
                for (Map.Entry<String, Integer> row : yearEntry.getValue().entrySet()) {
                    if (row.getValue() == null) continue;
                    totals.merge(provinceOf(row.getKey()), row.getValue(), Integer::sum);
                }
                yearBudget.put(year, totals);
            }
            log.info("已加载 {} 个年度的文物保护资金预算，覆盖 {} 个省级行政区",
                    yearBudget.size(), yearBudget.isEmpty() ? 0 : yearBudget.values().iterator().next().size());
        } catch (Exception e) {
            log.error("加载预算数据失败：{}", e.getMessage());
        }
    }

    /** 指定省份、指定年度的预算（万元），找不到时返回 0。 */
    public int getBudgetForProvince(String province, int year) {
        Map<String, Integer> totals = yearBudget.get(year);
        if (totals == null) return 0;
        return totals.getOrDefault(provinceOf(province), 0);
    }

    /** 指定年度全部省份预算，按金额降序返回。 */
    public Map<String, Integer> getBudgets(int year) {
        Map<String, Integer> totals = yearBudget.get(year);
        if (totals == null) return Collections.emptyMap();
        Map<String, Integer> sorted = new LinkedHashMap<>();
        totals.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed())
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    public Map<Integer, Map<String, Integer>> all() {
        return Collections.unmodifiableMap(yearBudget);
    }

    /** 统一省级名称：去括号、去后缀，计划单列市折算到省。 */
    public static String provinceOf(String raw) {
        if (raw == null) return "";
        String name = raw.trim();
        int bracket = name.indexOf('（');
        if (bracket > 0) name = name.substring(0, bracket);
        bracket = name.indexOf('(');
        if (bracket > 0) name = name.substring(0, bracket);
        name = name.trim();
        String city = CITY_TO_PROVINCE.get(name);
        if (city != null) return city;
        for (String suffix : PROVINCE_SUFFIX) {
            if (name.endsWith(suffix) && name.length() > suffix.length()) {
                name = name.substring(0, name.length() - suffix.length());
                break;
            }
        }
        if (name.startsWith("内蒙古")) return "内蒙古";
        if (name.startsWith("黑龙江")) return "黑龙江";
        return name;
    }
}
