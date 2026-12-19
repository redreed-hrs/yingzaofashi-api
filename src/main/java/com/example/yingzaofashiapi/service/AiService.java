package com.example.yingzaofashiapi.service;

import com.example.yingzaofashiapi.clustering.FeatureSpace;
import com.example.yingzaofashiapi.dao.AiAnswerDTO;
import com.example.yingzaofashiapi.dao.ClusterProfileDTO;
import com.example.yingzaofashiapi.dao.HeritagePointDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 古建筑文化旅行 AI 助手（DeepSeek 大模型 + 本地数据双通道）。
 *
 * <p>与常见的“把问题直接转发给大模型”的做法不同，这里有三层设计：
 * <ol>
 *   <li><b>本地数据接地</b>：先从数据库统计省份/朝代/类型分布、聚类画像、财政投入，
 *       再筛出与问题相关的真实遗产点作为候选，作为提示词的事实依据；</li>
 *   <li><b>结构化输出</b>：要求模型只返回固定 JSON（标题/摘要/段落/追问），
 *       后端归一化后交给前端按卡片渲染，避免大段文本直接铺在页面上；</li>
 *   <li><b>降级兜底</b>：模型不可用时，用同一套结构由本地数据生成答复，
 *       保证演示环境断网也能出结果。</li>
 * </ol>
 */
@Slf4j
@Service
public class AiService {

    private static final int MAX_QUESTION_LENGTH = 400;
    private static final int HISTORY_LIMIT = 4;
    private static final int MAX_TOKENS = 1800;
    private static final int MAX_CANDIDATES = 12;
    private static final int MAX_SECTIONS = 4;

    private static final List<String> ICONS = Arrays.asList("culture", "travel", "data", "tip");

    /** 系统提示词：角色设定 + 输出契约 + 内容规范。 */
    private static final String SYSTEM_PROMPT =
            "你是「木览青数」平台的古建筑遗产研究助理，兼具建筑史学者与文化旅游规划师双重身份。"
                    + "你的回答必须同时做到：用通俗语言做文化普及、给出可落地的旅行参考、引用平台本地数据。\n"
                    + "【输出契约】只输出一个 JSON 对象，不要输出 Markdown、代码块或任何解释文字。结构如下：\n"
                    + "{\"title\":\"不超过18字的标题\",\"summary\":\"2~3句总述\","
                    + "\"mode\":\"travel|culture|data|general\","
                    + "\"sections\":[{\"heading\":\"段落标题\",\"icon\":\"culture|travel|data|tip\","
                    + "\"bullets\":[\"要点，每条不超过45字\"],"
                + "\"items\":[{\"name\":\"遗产点或线路名\",\"meta\":\"时代---省市---类型\",\"desc\":\"不超过50字的看点\"}]}],"
                    + "\"followUps\":[\"3个自然的追问\"]}\n"
                    + "【内容要求】\n"
                    + "1. 文化解读段落（icon=culture）：讲清时代背景、营造特征与专业术语（如材分制、斗栱、举折、减柱造），"
                    + "必要时点出《营造法式》中的对应制度。\n"
                    + "2. 旅行参考段落（icon=travel）：必须使用候选遗产点的真实名称，按地理顺序组织为1~2条线路，"
                    + "每条线路给出3~6个点位，并包含交通、季节、预约等实用信息。\n"
                    + "3. 数据依据段落（icon=data）：引用给定的本地统计数据，禁止编造数字；没有数据时说明数据来源。\n"
                    + "4. 实用贴士段落（icon=tip）：给出保护提示、参观礼仪或避坑建议。\n"
                    + "5. 段落总数 2~4 个，bullets 每段不超过 5 条，items 不超过 6 条；没有内容的字段可省略。\n"
                    + "6. 全部使用简体中文；语气自然、专业、可读，避免空话套话。";

    private final HeritageService heritageService;
    private final BudgetService budgetService;
    private final EnhancedClusteringService clusteringService;
    private final StatisticsService statisticsService;
    private final ObjectMapper mapper = new ObjectMapper();
    private final RestTemplate restTemplate;

    @Value("${deepseek.api.key:}")
    private String apiKey;

    @Value("${deepseek.api.base-url:https://api.deepseek.com}")
    private String baseUrl;

    @Value("${deepseek.api.model:deepseek-chat}")
    private String model;

    public AiService(HeritageService heritageService,
                     BudgetService budgetService,
                     EnhancedClusteringService clusteringService,
                     StatisticsService statisticsService,
                     @Value("${deepseek.api.timeout:60000}") int timeout) {
        this.heritageService = heritageService;
        this.budgetService = budgetService;
        this.clusteringService = clusteringService;
        this.statisticsService = statisticsService;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(timeout);
        this.restTemplate = new RestTemplate(factory);
    }

    /** 问答主入口。 */
    public AiAnswerDTO chat(String question, List<Map<String, String>> history) {
        long started = System.currentTimeMillis();
        String text = question == null ? "" : question.trim();
        if (text.isEmpty()) {
            return emptyAnswer("请先输入想了解的古建筑问题，例如“山西有哪些必看的唐构建筑？”");
        }
        if (text.length() > MAX_QUESTION_LENGTH) {
            text = text.substring(0, MAX_QUESTION_LENGTH);
        }

        Grounding grounding = buildGrounding(text);
        AiAnswerDTO answer;
        try {
            String raw = callModel(text, history, grounding);
            answer = normalize(raw, text, grounding);
            answer.setModel(model);
        } catch (Exception e) {
            log.warn("DeepSeek 调用失败，改用本地数据兜底：{}", e.getMessage());
            answer = fallback(text, grounding);
            answer.setModel("local-fallback");
        }
        answer.setElapsedMs(System.currentTimeMillis() - started);
        return answer;
    }

    public Map<String, Object> status() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("configured", apiKey != null && !apiKey.trim().isEmpty());
        status.put("model", model);
        status.put("baseUrl", baseUrl);
        return status;
    }

    // ======================== 模型调用 ========================

    private String callModel(String question, List<Map<String, String>> history, Grounding g) throws Exception {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalStateException("未配置 DeepSeek API Key");
        }
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(message("system", SYSTEM_PROMPT + "\n\n" + g.toPrompt()));
        if (history != null) {
            int from = Math.max(0, history.size() - HISTORY_LIMIT);
            for (Map<String, String> turn : history.subList(from, history.size())) {
                String role = turn.get("role");
                String content = turn.get("content");
                if (content == null || content.trim().isEmpty()) continue;
                if (!"user".equals(role) && !"assistant".equals(role)) continue;
                messages.add(message(role, truncate(content, 600)));
            }
        }
        messages.add(message("user", question));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("response_format", Collections.singletonMap("type", "json_object"));
        body.put("temperature", 0.5);
        body.put("max_tokens", MAX_TOKENS);
        body.put("stream", false);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey.trim());
        HttpEntity<String> entity = new HttpEntity<>(mapper.writeValueAsString(body), headers);

        String url = baseUrl.replaceAll("/+$", "") + "/chat/completions";
        ResponseEntity<String> response = restTemplate.postForEntity(url, entity, String.class);
        JsonNode root = mapper.readTree(response.getBody());
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.size() == 0) {
            throw new IllegalStateException("模型未返回内容");
        }
        String content = choices.get(0).path("message").path("content").asText("");
        if (content.trim().isEmpty()) {
            throw new IllegalStateException("模型返回内容为空");
        }
        return content;
    }

    private static Map<String, String> message(String role, String content) {
        Map<String, String> map = new HashMap<>();
        map.put("role", role);
        map.put("content", content);
        return map;
    }

    // ======================== 输出归一化 ========================

    private AiAnswerDTO normalize(String raw, String question, Grounding g) throws Exception {
        JsonNode root = mapper.readTree(extractJson(raw));
        AiAnswerDTO answer = new AiAnswerDTO();
        answer.setTitle(truncate(text(root, "title"), 40));
        answer.setSummary(truncate(text(root, "summary"), 260));
        answer.setFollowUps(strings(root.path("followUps"), 4, 40));
        answer.setFacts(facts(g));

        List<AiAnswerDTO.Section> sections = new ArrayList<>();
        JsonNode nodes = root.path("sections");
        if (nodes.isArray()) {
            for (JsonNode node : nodes) {
                String heading = truncate(text(node, "heading"), 24);
                List<String> bullets = strings(node.path("bullets"), 6, 90);
                List<AiAnswerDTO.Item> items = items(node.path("items"));
                if (heading.isEmpty() || (bullets.isEmpty() && items.isEmpty())) continue;
                AiAnswerDTO.Section section = new AiAnswerDTO.Section();
                section.setHeading(heading);
                section.setIcon(icon(text(node, "icon"), heading));
                section.setBullets(bullets);
                section.setItems(items);
                sections.add(section);
                if (sections.size() >= MAX_SECTIONS) break;
            }
        }
        if (answer.getTitle().isEmpty() && answer.getSummary().isEmpty() && sections.isEmpty()) {
            throw new IllegalStateException("模型返回结构不完整");
        }
        if (answer.getTitle().isEmpty()) answer.setTitle(truncate(question, 24));
        answer.setSections(sections);
        answer.setMode(mode(text(root, "mode"), g, question));
        answer.setGrounded(true);
        if (answer.getFollowUps().isEmpty()) answer.setFollowUps(defaultFollowUps(g));
        return answer;
    }

    /** 兼容模型偶尔包裹代码块或前后缀说明的情况。 */
    private static String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start >= 0 && end > start) return raw.substring(start, end + 1);
        return raw;
    }

    private static String icon(String value, String heading) {
        if (value != null && ICONS.contains(value)) return value;
        if (heading.contains("旅行") || heading.contains("线路") || heading.contains("行程")) return "travel";
        if (heading.contains("数据") || heading.contains("统计")) return "data";
        if (heading.contains("贴士") || heading.contains("提示") || heading.contains("注意")) return "tip";
        return "culture";
    }

    private static String mode(String value, Grounding g, String question) {
        if (value != null && (value.equals("travel") || value.equals("culture")
                || value.equals("data") || value.equals("general"))) {
            return value;
        }
        if (containsAny(question, "旅行", "旅游", "线路", "攻略", "怎么玩", "行程", "几天", "自驾")) return "travel";
        if (containsAny(question, "多少", "排名", "统计", "预算", "对比", "数据", "分布")) return "data";
        if (g.matchedEra != null || g.matchedType != null) return "culture";
        return "general";
    }

    private List<AiAnswerDTO.Item> items(JsonNode nodes) {
        List<AiAnswerDTO.Item> items = new ArrayList<>();
        if (!nodes.isArray()) return items;
        for (JsonNode node : nodes) {
            String name = truncate(text(node, "name"), 40);
            if (name.isEmpty()) continue;
            AiAnswerDTO.Item item = new AiAnswerDTO.Item();
            item.setName(name);
            item.setMeta(truncate(text(node, "meta"), 40));
            item.setDesc(truncate(text(node, "desc"), 80));
            items.add(item);
            if (items.size() >= 6) break;
        }
        return items;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText().trim() : "";
    }

    private static List<String> strings(JsonNode nodes, int limit, int maxLength) {
        List<String> list = new ArrayList<>();
        if (!nodes.isArray()) return list;
        for (JsonNode node : nodes) {
            if (!node.isTextual()) continue;
            String value = truncate(node.asText().trim(), maxLength);
            if (!value.isEmpty()) list.add(value);
            if (list.size() >= limit) break;
        }
        return list;
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        String text = value.replace("·", "---").replaceAll("\\s+", " ").trim();
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    private static String eraSummary(List<ClusterProfileDTO.EraCount> distribution) {
        if (distribution == null || distribution.isEmpty()) return "年代未知";
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(4, distribution.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append("、");
            ClusterProfileDTO.EraCount era = distribution.get(i);
            sb.append(era.getName()).append(" ").append(era.getCount()).append(" 处");
        }
        if (distribution.size() > limit) sb.append(" 等 ").append(distribution.size()).append(" 个时代");
        return sb.toString();
    }

    // ======================== 本地数据接地 ========================

    private Grounding buildGrounding(String question) {
        Grounding g = new Grounding();
        g.all = heritageService.getAllHeritagePoints();
        g.total = g.all.size();

        Map<String, Integer> types = new HashMap<>();
        Set<String> provinceNames = new LinkedHashSet<>();
        for (HeritagePointDTO p : g.all) {
            String province = FeatureSpace.shortProvince(p.getProvince());
            if (!province.isEmpty()) provinceNames.add(province);
            bump(types, FeatureSpace.mainTypeName(p.getType()));
        }
        // 省份与朝代统计采用与前端图表一致的汇总口径
        g.provinceCounts = statisticsService.getProvinceCounts();
        g.eraCounts = statisticsService.getDynastyCounts();
        g.typeCounts = sorted(types);
        provinceNames.addAll(g.provinceCounts.keySet());
        g.budgets = sorted(budgetService.getBudgets(2025));

        g.matchedProvince = detectProvince(question, provinceNames);
        g.matchedEra = detectEra(question);
        g.matchedType = detectType(question);
        g.candidates = candidates(g, question);
        try {
            g.clusters = clusteringService.getClusterProfiles(0);
        } catch (Exception e) {
            g.clusters = Collections.emptyList();
        }
        g.mode = mode(null, g, question);
        return g;
    }

    private static String detectProvince(String question, Set<String> provinceNames) {
        for (String name : provinceNames) {
            if (name.length() >= 2 && question.contains(name)) return name;
        }
        return null;
    }

    /**
     * 识别问题中的朝代。
     * 单字朝代名（唐、宋、金…）必须带“代/朝/构”等后缀才认定，避免“资金”命中“金”、“华夏”命中“夏”。
     */
    private static String detectEra(String question) {
        String[][] aliases = {
                {"西周", "西周春秋"}, {"春秋", "西周春秋"}, {"东周", "战国"},
                {"近代", "清"}, {"魏晋", "三国"}
        };
        for (String[] alias : aliases) {
            if (question.contains(alias[0])) return alias[1];
        }
        String[] eras = FeatureSpace.eraNames();
        for (String era : eras) {
            if (era.length() >= 2 && question.contains(era)) return era;
        }
        String[] suffixes = {"代", "朝", "构", "式", "时期", "建筑", "风"};
        for (String era : eras) {
            if (era.length() != 1) continue;
            for (String suffix : suffixes) {
                if (question.contains(era + suffix)) return era;
            }
        }
        return null;
    }

    private static String detectType(String question) {
        String[][] map = {
                {"古建筑", "古建", "木构", "寺庙", "宫", "塔", "桥"}, {"古遗址", "遗址"},
                {"古墓葬", "墓葬", "陵"}, {"石窟", "石刻"}, {"近现代", "近代", "民国"}
        };
        String[] names = {"古建筑", "古遗址", "古墓葬", "石窟寺及石刻", "近现代重要史迹及代表性建筑"};
        for (int i = 0; i < map.length; i++) {
            if (containsAny(question, map[i])) return names[i];
        }
        return null;
    }

    /** 依据识别出的省份/朝代/类型筛选候选遗产点，供模型组织线路与解读。 */
    private List<HeritagePointDTO> candidates(Grounding g, String question) {
        List<HeritagePointDTO> matched = new ArrayList<>();
        for (HeritagePointDTO p : g.all) {
            if (g.matchedProvince != null
                    && !FeatureSpace.shortProvince(p.getProvince()).equals(g.matchedProvince)) continue;
            if (g.matchedEra != null && !FeatureSpace.inEra(p.getPeriod(), g.matchedEra)) continue;
            if (g.matchedType != null && !FeatureSpace.mainTypeName(p.getType()).equals(g.matchedType)) continue;
            matched.add(p);
        }
        if (matched.isEmpty()) {
            matched = g.all;
        }
        matched.sort(Comparator
                .comparingInt((HeritagePointDTO p) -> batchOrder(p.getBatch()))
                .thenComparing(p -> p.getName() == null ? "" : p.getName()));
        return new ArrayList<>(matched.subList(0, Math.min(MAX_CANDIDATES, matched.size())));
    }

    private static int batchOrder(String batch) {
        if (batch == null) return 99;
        String[] cn = {"一", "二", "三", "四", "五", "六", "七", "八"};
        for (int i = 0; i < cn.length; i++) {
            if (batch.contains("第" + cn[i] + "批")) return i + 1;
        }
        return 99;
    }

    /** 提供给前端的“数据事实卡”，全部由本地统计生成，保证数字可信。 */
    private List<AiAnswerDTO.Fact> facts(Grounding g) {
        List<AiAnswerDTO.Fact> facts = new ArrayList<>();
        if (g.matchedProvince != null) {
            Integer count = g.provinceCounts.get(g.matchedProvince);
            facts.add(fact(g.matchedProvince + "遗产点", (count == null ? 0 : count) + " 处"));
        }
        if (g.matchedEra != null) {
            Integer count = g.eraCounts.get(g.matchedEra);
            facts.add(fact(g.matchedEra + "遗产点", (count == null ? 0 : count) + " 处"));
        }
        if (g.matchedProvince != null) {
            int budget = budgetService.getBudgetForProvince(g.matchedProvince, 2025);
            if (budget > 0) facts.add(fact("2025 年文物保护资金", budget + " 万元"));
        }
        ClusterProfileDTO relevant = relevantCluster(g);
        boolean clusterHelpful = relevant != null
                && (!"data".equals(g.mode) || g.matchedProvince != null);
        if (clusterHelpful) {
            facts.add(fact("匹配聚类", relevant.getClusterName() + " " + relevant.getSize() + " 处"));
        }
        if (facts.size() < 4) {
            facts.add(g.matchedProvince == null
                    ? fact("省级排名前三", topLabels(g.provinceCounts, 3))
                    : fact("遗产样本总量", g.total + " 处"));
        }
        return facts.size() > 4 ? new ArrayList<>(facts.subList(0, 4)) : facts;
    }

    /** 优先选用与提问省份相关的聚类画像，否则取规模最大的聚类。 */
    private ClusterProfileDTO relevantCluster(Grounding g) {
        if (g.clusters == null || g.clusters.isEmpty()) return null;
        if (g.matchedProvince != null) {
            for (ClusterProfileDTO cluster : g.clusters) {
                if (cluster.getProvinces() != null && cluster.getProvinces().contains(g.matchedProvince)) {
                    return cluster;
                }
            }
        }
        return g.clusters.get(0);
    }

    private static AiAnswerDTO.Fact fact(String label, String value) {
        AiAnswerDTO.Fact fact = new AiAnswerDTO.Fact();
        fact.setLabel(label);
        fact.setValue(value);
        return fact;
    }

    // ======================== 本地兜底答复 ========================

    private AiAnswerDTO fallback(String question, Grounding g) {
        AiAnswerDTO answer = new AiAnswerDTO();
        answer.setMode(mode(null, g, question));
        answer.setGrounded(true);
        answer.setFacts(facts(g));

        String place = g.matchedProvince == null ? "全国" : g.matchedProvince;
        String era = g.matchedEra == null ? "" : g.matchedEra;
        String eraTitle = era.isEmpty() ? "" :
                (era.endsWith("时代") ? era : ("西周春秋".equals(era) ? era + "时期" : era + "代"));
        answer.setTitle(place + eraTitle + "古建文化解读与旅行参考");
        answer.setSummary("根据平台收录的 " + g.total + " 处全国重点文物保护单位统计，"
                + (g.matchedProvince == null ? "全国遗产点分布呈现“北密南疏、东多西少”的格局。"
                : place + "共有 " + g.provinceCounts.getOrDefault(place, 0) + " 处遗产点。")
                + "以下内容由本地数据自动生成，可作为出行与研究的基础参考。");

        AiAnswerDTO.Section culture = new AiAnswerDTO.Section();
        culture.setHeading("文化解读");
        culture.setIcon("culture");
        culture.setBullets(cultureBullets(g));
        answer.setSections(new ArrayList<>(Collections.singletonList(culture)));

        AiAnswerDTO.Section travel = new AiAnswerDTO.Section();
        travel.setHeading("旅行参考");
        travel.setIcon("travel");
        travel.setBullets(Arrays.asList(
                "建议按“城市—郊区—乡村”的顺序安排，单日不跨两个地级市。",
                "春末秋初气候适宜，避开暑期与长假高峰；山区路段注意雨雪。",
                "多数国保单位需提前预约或联系文管所，参观时勿触碰彩画与砖雕。"));
        List<AiAnswerDTO.Item> items = new ArrayList<>();
        for (HeritagePointDTO p : g.candidates) {
            AiAnswerDTO.Item item = new AiAnswerDTO.Item();
            item.setName(p.getName());
            item.setMeta(join(p.getPeriod(), FeatureSpace.shortProvince(p.getProvince()), p.getCity()));
            item.setDesc(FeatureSpace.functionName(p.getName(), p.getType()) + "---" + p.getType());
            items.add(item);
            if (items.size() >= 6) break;
        }
        travel.setItems(items);
        answer.getSections().add(travel);

        AiAnswerDTO.Section data = new AiAnswerDTO.Section();
        data.setHeading("数据依据");
        data.setIcon("data");
        data.setBullets(Arrays.asList(
                "省级分布：" + topLabels(g.provinceCounts, 4),
                "时代分布：" + topLabels(g.eraCounts, 4),
                "类型构成：" + topLabels(g.typeCounts, 3),
                "聚类结果：" + (g.clusters.isEmpty() ? "暂未生成"
                        : g.clusters.get(0).getClusterName() + "（" + g.clusters.get(0).getSize() + " 处）")));
        answer.getSections().add(data);

        answer.setFollowUps(defaultFollowUps(g));
        return answer;
    }

    private List<String> cultureBullets(Grounding g) {
        List<String> bullets = new ArrayList<>();
        if (g.matchedEra != null) {
            bullets.add(eraCulture(g.matchedEra));
        } else {
            bullets.add("中国古代木构建筑以台基、屋身、屋顶三段式为基本形制，靠榫卯与斗栱实现柔性连接。");
        }
        if (g.matchedType != null) {
            bullets.add(typeCulture(g.matchedType));
        } else {
            bullets.add("北宋《营造法式》确立“以材为祖”的模数体系，把设计与用工纳入标准化管理。");
        }
        if (g.matchedProvince != null) {
            bullets.add(g.matchedProvince + "跨越 " + g.provinceCounts.getOrDefault(g.matchedProvince, 0)
                    + " 处国保单位，是理解中国早期木构与地域营造体系的关键样本区。");
        } else {
            bullets.add("全国遗产点以山西、河南、河北最为密集，形成“黄河中下游—太行山”弧形集聚带。");
        }
        return bullets;
    }

    private static String eraCulture(String era) {
        switch (era) {
            case "唐":
                return "唐代木构斗栱雄大、出檐深远，用材硕大而不失比例，国内现存实例稀少且多集中于山西。";
            case "五代":
                return "五代木构承唐启宋，构件仍显雄浑，现存实例极少，是观察唐宋过渡的关键标本。";
            case "宋":
                return "宋代《营造法式》确立材分°模数与举折之制，殿堂与厅堂分化，屋面曲线趋于柔和。";
            case "辽":
                return "辽代木构保留唐风，常用减柱与移柱手法扩大室内空间，典型如应县木塔、华严寺。";
            case "金":
                return "金代建筑在辽宋之间取舍，斗栱趋于繁复，出现大额枋与减柱造的成熟做法。";
            case "元":
                return "元代木构用材趋粗、斗栱简化，减柱造与草栿做法普及，呈现粗犷有力的地方风格。";
            case "明":
                return "明代官式建筑定型：斗栱尺度缩小、榫卯简化、砖石普及，形成今日紫禁城的格局。";
            case "清":
                return "清代以《工程做法则例》规范营造，斗栱趋于装饰化，彩画与装修工艺高度精细。";
            case "汉":
                return "汉代以高台建筑、夯土台基与阙为代表，木构实体罕见，遗存多为阙、墓室与画像石。";
            case "秦":
                return "秦代建筑以咸阳宫、长城与陵墓体系为代表，规模宏巨，体现统一的工程组织能力。";
            case "新石器时代":
                return "新石器时代聚落以半地穴、木骨泥墙为特征，是中华建筑木构体系的最早源头。";
            default:
                return "这一时期的建筑遗存以遗址、墓葬或早期木构为主，是理解营造技术演进的实物线索。";
        }
    }

    private static String typeCulture(String type) {
        if (type.contains("古遗址")) return "古遗址类遗产记录的是聚落、城址与窑址的原地层信息，重在“场”而非“屋”。";
        if (type.contains("古墓葬")) return "古墓葬的地面建筑（阙、神道、石像生）与地下墓室共同构成礼制空间序列。";
        if (type.contains("石窟")) return "石窟寺与石刻把建筑、雕塑、壁画融为一体，是佛教中国化的空间见证。";
        if (type.contains("近现代")) return "近现代史迹与代表性建筑记录了传统营造与西方技术的交汇过程。";
        return "古建筑类遗产是木构、砖石、彩画、装修等营造技艺的集中载体，也是《营造法式》研究的实物对照。";
    }

    private List<String> defaultFollowUps(Grounding g) {
        List<String> followUps = new ArrayList<>();
        String place = g.matchedProvince == null ? "山西" : g.matchedProvince;
        followUps.add(place + "有哪些适合三天的古建旅行线路？");
        followUps.add("唐、宋、明三代木构在结构上有哪些关键差异？");
        followUps.add("聚类结果里各区域古建筑风格有什么不同？");
        return followUps;
    }

    private static AiAnswerDTO emptyAnswer(String message) {
        AiAnswerDTO answer = new AiAnswerDTO();
        answer.setTitle("请输入问题");
        answer.setSummary(message);
        answer.setSections(Collections.<AiAnswerDTO.Section>emptyList());
        answer.setFacts(Collections.<AiAnswerDTO.Fact>emptyList());
        answer.setFollowUps(Arrays.asList("山西有哪些必看的唐构古建？", "推荐一条3天的北京古建线路",
                "2025年文物保护预算最高的省份？"));
        answer.setMode("general");
        answer.setGrounded(false);
        answer.setElapsedMs(0L);
        return answer;
    }

    // ======================== 小工具 ========================

    private static void bump(Map<String, Integer> map, String key) {
        if (key == null || key.isEmpty()) return;
        map.merge(key, 1, Integer::sum);
    }

    private static Map<String, Integer> sorted(Map<String, Integer> source) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(source.entrySet());
        entries.sort((a, b) -> b.getValue() - a.getValue());
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : entries) result.put(e.getKey(), e.getValue());
        return result;
    }

    private static String topLabels(Map<String, Integer> sorted, int n) {
        List<String> parts = new ArrayList<>();
        int i = 0;
        for (Map.Entry<String, Integer> e : sorted.entrySet()) {
            if (i++ >= n) break;
            parts.add(e.getKey() + " " + e.getValue());
        }
        return parts.isEmpty() ? "暂无数据" : String.join("、", parts);
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) return true;
        }
        return false;
    }

    private static String join(String... parts) {
        List<String> values = new ArrayList<>();
        for (String part : parts) {
            if (part != null && !part.trim().isEmpty()) values.add(part.trim());
        }
        return String.join("---", values);
    }

    /** 本地数据上下文：既用于提示词，也用于前端事实卡。 */
    private static final class Grounding {
        List<HeritagePointDTO> all = Collections.emptyList();
        int total;
        Map<String, Integer> provinceCounts = Collections.emptyMap();
        Map<String, Integer> eraCounts = Collections.emptyMap();
        Map<String, Integer> typeCounts = Collections.emptyMap();
        Map<String, Integer> budgets = Collections.emptyMap();
        List<ClusterProfileDTO> clusters = Collections.emptyList();
        List<HeritagePointDTO> candidates = Collections.emptyList();
        String matchedProvince;
        String matchedEra;
        String matchedType;
        String mode = "general";

        /** 生成的提示词片段（控制长度，避免超长上下文）。 */
        String toPrompt() {
            StringBuilder sb = new StringBuilder();
            sb.append("【平台本地数据摘要】\n");
            sb.append("- 遗产样本：").append(total).append(" 处全国重点文物保护单位，覆盖 ")
                    .append(provinceCounts.size()).append(" 个省级行政区。\n");
            sb.append("- 省级分布（降序）：").append(topLabels(provinceCounts, 8)).append("\n");
            sb.append("- 时代分布：").append(topLabels(eraCounts, 8)).append("\n");
            sb.append("- 类型构成：").append(topLabels(typeCounts, 5)).append("\n");
            sb.append("- 2025 年文物保护资金（万元，降序）：").append(topLabels(budgets, 6)).append("\n");
            if (!clusters.isEmpty()) {
                sb.append("- 分层加权 K-Means++ 聚类结果：\n");
                for (int i = 0; i < Math.min(6, clusters.size()); i++) {
                    ClusterProfileDTO c = clusters.get(i);
                    sb.append("  --- ").append(c.getClusterName()).append("：").append(c.getSize()).append(" 处，质心 ")
                            .append(c.getCenterLng()).append("°E/").append(c.getCenterLat()).append("°N，主导 ")
                            .append(c.getDominantType()).append("---").append(eraSummary(c.getEraDistribution()))
                            .append("，代表：").append(String.join("、", c.getSamples())).append("\n");
                }
            }
            if (matchedProvince != null || matchedEra != null || matchedType != null) {
                sb.append("- 用户关注：")
                        .append(matchedProvince == null ? "" : matchedProvince + " ")
                        .append(matchedEra == null ? "" : matchedEra + " ")
                        .append(matchedType == null ? "" : matchedType).append("\n");
            }
            sb.append("- 相关候选遗产点（可直接用于线路编排）：\n");
            for (HeritagePointDTO p : candidates) {
                sb.append("  --- ").append(p.getName()).append("（").append(join(p.getPeriod(),
                        FeatureSpace.shortProvince(p.getProvince()), p.getCity())).append("，")
                        .append(FeatureSpace.functionName(p.getName(), p.getType())).append("）\n");
            }
            return sb.toString();
        }
    }
}
