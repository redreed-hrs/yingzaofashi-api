package com.example.yingzaofashiapi.clustering;

import com.example.yingzaofashiapi.dao.HeritagePointDTO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 时空特征空间构建器（12 维，全部归一化到 [0,1]）。
 *
 * <p>维度的设计遵循“空间—时间—属性—环境”四类信息互补的原则：
 * <pre>
 *  0 经度        空间位置
 *  1 纬度        空间位置
 *  2 起始朝代    时间（0=旧石器时代 … 19=清，数字纪年为 19.6）
 *  3 文物大类    属性（古建筑/古遗址/古墓葬/石窟石刻/近现代史迹）
 *  4 细分形制    属性（寺、塔、桥、窑、陵、宅…由名称提取）
 *  5 保护批次    属性（第 1~8 批全国重点文保单位）
 *  6 聚落层级    属性（市辖区/县级市/县旗，反映城—郊—乡差异）
 *  7 世界遗产    环境（是否为世界文化遗产关联点）
 *  8 聚集密度    环境（1.5° 邻域内同类点数量的对数归一化）
 *  9 功能属性    属性（宗教祭祀/宫殿官署/民居宅第/园林/城垣关隘/水利交通/陵墓/遗址/文教/军事/其他）
 * 10 时代跨度    时间（“唐至宋”这类跨代遗产的时间长度）
 * 11 财政投入    环境（所在省份 2025 年文物保护资金，log 归一化）
 * </pre>
 * 所有取值均与数据库字段一一对应、可解释、可复现，便于论文复述。
 */
public final class FeatureSpace {

    public static final int DIM = 12;

    public static final String[] FEATURE_NAMES = {
            "经度", "纬度", "起始朝代", "文物大类", "细分形制", "保护批次",
            "聚落层级", "世界遗产", "聚集密度", "功能属性", "时代跨度", "财政投入"
    };

    /** 朝代（时代）序列，顺序即时间先后。西周与春秋合并为“西周春秋”，保持 20 个时代桶。 */
    private static final String[] ERAS = {
            "旧石器时代", "新石器时代", "夏", "商", "西周春秋", "战国", "秦", "汉", "三国", "晋",
            "南北朝", "隋", "唐", "五代", "宋", "辽", "金", "元", "明", "清"
    };

    /**
     * 每个时代用于匹配的别名。匹配前会屏蔽“公元/公元前”，并按别名长度从长到短占用字符区间，
     * 从而避免“西夏”被“夏”、“东周”被“周”、“北魏”被“魏”重复命中。
     */
    private static final String[][] ERA_ALIASES = {
            {"旧石器", "更新世"}, {"新石器"}, {"夏", "青铜时代"}, {"商", "殷"},
            {"西周", "春秋", "周"}, {"战国", "东周"}, {"秦"},
            {"西汉", "东汉", "汉", "高句丽"}, {"三国", "曹魏", "魏晋", "蜀", "蜀汉", "吴"},
            {"东晋", "西晋", "晋", "十六国"},
            {"南北朝", "北魏", "东魏", "西魏", "北齐", "北周", "南朝", "北朝"},
            {"隋"}, {"唐", "南诏", "渤海"}, {"五代", "十国", "大理"}, {"北宋", "南宋", "宋", "西夏"},
            {"辽"}, {"金"}, {"元"}, {"明"}, {"清", "近代"}
    };

    private static final Pattern BCE_PATTERN = Pattern.compile("公元前\\s*(\\d{1,4})");
    private static final Pattern CENTURY_PATTERN = Pattern.compile("(公元前\\s*)?(\\d{1,2})\\s*世纪");
    private static final Pattern YEAR_PATTERN = Pattern.compile("\\d{3,4}");
    private static final List<AliasTerm> ALIAS_TERMS = buildAliasTerms();

    private static final String[] MAIN_TYPES = {
            "古建筑", "古遗址", "古墓葬", "石窟寺及石刻", "近现代重要史迹及代表性建筑", "其他"
    };

    private static final String[] FINE_TYPES = {
            "寺", "塔", "陵", "墓", "桥", "窑", "城", "阙", "庙", "宫",
            "观", "祠", "堂", "阁", "楼", "台", "坊", "宅", "园", "窟", "关", "渠", "堰", "渡"
    };

    private static final String[] FUNCTIONS = {
            "宗教祭祀", "宫殿官署", "民居宅第", "园林景观", "城垣关隘",
            "水利交通", "陵墓", "遗址窑矿", "文教", "军事卫所", "其他"
    };

    private static final String[][] FUNCTION_KEYWORDS = {
            {"寺", "庙", "观", "祠", "庵", "塔", "堂", "殿", "教堂", "清真"},
            {"宫", "殿", "衙", "府", "署", "监", "阁", "楼", "朝", "坛"},
            {"宅", "院", "故居", "旧居", "民居", "庄", "第"},
            {"园", "林", "苑", "亭", "榭", "舫"},
            {"城", "墙", "关", "门", "堡", "寨", "烽", "燧", "台"},
            {"桥", "闸", "堰", "渠", "运河", "码头", "渡", "堤", "塘"},
            {"陵", "墓", "冢", "坟", "棺"},
            {"遗址", "窑", "矿", "窖", "址", "堆", "穴"},
            {"书院", "学", "贡院", "文庙", "藏书", "考棚", "试院"},
            {"卫", "所", "营", "屯", "堡"}
    };

    /** 中国世界文化遗产中与本数据集相关的关键词。 */
    private static final String[] WORLD_HERITAGE = {
            "故宫", "长城", "布达拉宫", "大昭寺", "罗布林卡", "颐和园", "天坛", "平遥", "丽江", "苏州园林",
            "西递", "宏村", "皖南古村落", "云冈", "龙门", "大足", "莫高窟", "避暑山庄",
            "宝顶山", "北山摩崖造象",
            "明孝陵", "清东陵", "清西陵", "十三陵", "开平碉楼", "土楼", "高句丽",
            "殷墟", "都江堰", "大运河", "丝绸之路", "良渚", "元上都", "土司", "鼓浪屿",
            "泉州", "西湖", "庐山", "五台山", "峨眉山", "武当山", "嵩山", "泰山", "孔庙"
    };

    private FeatureSpace() {
    }

    /**
     * 批量构建特征向量。
     *
     * @param points       同一批次（同一地理分区 / 同一朝代）的遗产点
     * @param budgetLookup 省份全称 → 2025 年文物保护资金（万元），可为 null
     */
    public static List<double[]> buildAll(List<HeritagePointDTO> points, ToIntFunction<String> budgetLookup) {
        int n = points.size();
        double[] density = localDensity(points);
        double[] logBudget = new double[n];
        double maxLogBudget = Math.log(50000.0);
        for (int i = 0; i < n; i++) {
            int amount = budgetLookup == null ? 0 : budgetLookup.applyAsInt(points.get(i).getProvince());
            logBudget[i] = Math.min(1.0, Math.log(amount + 1.0) / maxLogBudget);
        }
        List<double[]> vectors = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            HeritagePointDTO p = points.get(i);
            double[] v = new double[DIM];
            v[0] = clamp((safe(p.getLng()) - 73.0) / 62.0);
            v[1] = clamp((safe(p.getLat()) - 18.0) / 36.0);
            EraSpan span = parseEra(p.getPeriod());
            v[2] = Math.min(1.0, span.start / 19.0);
            v[3] = mainTypeCode(p.getType()) / (double) (MAIN_TYPES.length - 1);
            v[4] = fineTypeCode(p.getName()) / (double) FINE_TYPES.length;
            v[5] = (protectionLevel(p.getBatch()) - 1) / 7.0;
            v[6] = settlementLevel(p.getCity(), p.getCounty()) / 2.0;
            v[7] = isWorldHeritage(p.getName()) ? 1.0 : 0.0;
            v[8] = density[i];
            v[9] = functionCode(p.getName(), p.getType()) / (double) (FUNCTIONS.length - 1);
            v[10] = Math.min(1.0, span.length / 19.0);
            v[11] = logBudget[i];
            vectors.add(v);
        }
        return vectors;
    }

    /**
     * 计算每个点 1.5° 邻域内的邻居数量，取 log 后归一化。
     * 使用 1° 网格哈希，避免 O(n²) 全量比较。
     */
    public static double[] localDensity(List<HeritagePointDTO> points) {
        int n = points.size();
        double[] out = new double[n];
        if (n == 0) return out;
        double cell = 1.0;
        double radius = 1.5;
        Map<Long, List<Integer>> grid = new HashMap<>();
        for (int i = 0; i < n; i++) {
            grid.computeIfAbsent(cellKey(points.get(i), cell), k -> new ArrayList<>()).add(i);
        }
        int max = 1;
        int[] counts = new int[n];
        for (int i = 0; i < n; i++) {
            HeritagePointDTO a = points.get(i);
            int cx = (int) Math.floor(a.getLng() / cell);
            int cy = (int) Math.floor(a.getLat() / cell);
            int cnt = 0;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dy = -2; dy <= 2; dy++) {
                    List<Integer> bucket = grid.get(key(cx + dx, cy + dy));
                    if (bucket == null) continue;
                    for (int j : bucket) {
                        if (j == i) continue;
                        HeritagePointDTO b = points.get(j);
                        if (Math.abs(b.getLng() - a.getLng()) <= radius
                                && Math.abs(b.getLat() - a.getLat()) <= radius) {
                            cnt++;
                        }
                    }
                }
            }
            counts[i] = cnt;
            max = Math.max(max, cnt);
        }
        double logMax = Math.log(max + 1.0);
        for (int i = 0; i < n; i++) {
            out[i] = logMax <= 0 ? 0 : Math.log(counts[i] + 1.0) / logMax;
        }
        return out;
    }

    private static long cellKey(HeritagePointDTO p, double cell) {
        return key((int) Math.floor(p.getLng() / cell), (int) Math.floor(p.getLat() / cell));
    }

    private static long key(int x, int y) {
        return ((long) x << 32) ^ (y & 0xffffffffL);
    }

    /**
     * 从时代字段解析起始朝代与跨度（单位：朝代序号）。
     *
     * <p>支持三类写法：单朝/复合朝代名（“明至清”）；公元纪年（“641年”“1841年”）；
     * 公元世纪（“13世纪”）。数字年份按历史朝代边界映射（641 → 唐，1032 → 宋，1841 → 清），
     * 而不是一律按近现代处理；“公元/公元前”中的“元”不会误判为元朝。
     */
    public static EraSpan parseEra(String period) {
        String text = period == null ? "" : period.trim();
        boolean[] detected = detectEras(text);
        int first = -1;
        int last = -1;
        for (int e = 0; e < detected.length; e++) {
            if (!detected[e]) continue;
            if (first < 0) first = e;
            last = e;
        }
        if (first < 0) {
            boolean numeric = text.matches(".*\\d{3,4}.*");
            double start = numeric ? 19.6 : 19.0;
            return new EraSpan(Math.min(19.0, start), 0);
        }
        return new EraSpan(first, Math.max(0, last - first));
    }

    public static int eraIndex(String period) {
        return Math.min(ERAS.length - 1, (int) Math.floor(parseEra(period).start));
    }

    /** 解析该时代字段中出现的全部朝代标签（用于跨代统计与 AI 时代识别）。 */
    public static List<String> allEraLabels(String period) {
        String text = period == null ? "" : period.trim();
        boolean[] detected = detectEras(text);
        Set<String> labels = new LinkedHashSet<>();
        for (int e = 0; e < detected.length; e++) {
            if (detected[e]) labels.add(ERAS[e]);
        }
        if (labels.isEmpty()) {
            labels.add(text.matches(".*\\d{3,4}.*") ? "近现代" : "其他");
        }
        return new ArrayList<>(labels);
    }

    /** 标准化时代标签 → 0..19 的索引；未命中返回 -1。 */
    public static int eraIndexByName(String label) {
        if (label == null) return -1;
        String text = label.trim();
        for (int i = 0; i < ERAS.length; i++) {
            if (ERAS[i].equals(text)) return i;
        }
        return -1;
    }

    /** 按“起始时代”判断一条遗产记录是否属于某时代桶。 */
    public static boolean inEra(String period, String eraLabel) {
        int target = eraIndexByName(eraLabel);
        return target >= 0 && eraIndex(period) == target;
    }

    private static boolean[] detectEras(String text) {
        boolean[] detected = new boolean[ERAS.length];
        String masked = text.replace("公元前", "").replace("公元", "");
        boolean[] used = new boolean[masked.length()];
        for (AliasTerm term : ALIAS_TERMS) {
            int from = 0;
            while (from <= masked.length() - term.alias.length()) {
                int idx = masked.indexOf(term.alias, from);
                if (idx < 0) break;
                boolean overlap = false;
                for (int i = idx; i < idx + term.alias.length(); i++) {
                    if (used[i]) {
                        overlap = true;
                        break;
                    }
                }
                if (!overlap) {
                    detected[term.era] = true;
                    for (int i = idx; i < idx + term.alias.length(); i++) used[i] = true;
                }
                from = idx + term.alias.length();
            }
        }
        for (int year : parseNumericYears(text)) {
            int e = eraOfYear(year);
            if (e >= 0) detected[e] = true;
        }
        return detected;
    }

    /** 抽取数字年份（含公元前与世纪）。 */
    private static List<Integer> parseNumericYears(String text) {
        List<Integer> years = new ArrayList<>();
        Matcher century = CENTURY_PATTERN.matcher(text);
        while (century.find()) {
            int n = Integer.parseInt(century.group(2));
            years.add(century.group(1) == null ? n * 100 : -n * 100);
        }
        String remaining = CENTURY_PATTERN.matcher(text).replaceAll(" ");
        Matcher bce = BCE_PATTERN.matcher(remaining);
        while (bce.find()) {
            years.add(-Integer.parseInt(bce.group(1)));
        }
        remaining = BCE_PATTERN.matcher(remaining).replaceAll(" ");
        Matcher year = YEAR_PATTERN.matcher(remaining);
        while (year.find()) {
            years.add(Integer.parseInt(year.group()));
        }
        return years;
    }

    /** 公元年 → 20 个时代桶中的索引（历史朝代近似边界）；1912 年后返回 -1。 */
    private static int eraOfYear(int year) {
        if (year < -10000) return 0;
        if (year < -2070) return 1;
        if (year < -1600) return 2;
        if (year < -1046) return 3;
        if (year < -475) return 4;
        if (year < -221) return 5;
        if (year < -202) return 6;
        if (year < 220) return 7;
        if (year < 265) return 8;
        if (year < 420) return 9;
        if (year < 581) return 10;
        if (year < 618) return 11;
        if (year < 907) return 12;
        if (year < 960) return 13;
        if (year < 1271) return 14;
        if (year < 1368) return 17;
        if (year < 1644) return 18;
        return year <= 1911 ? 19 : -1;
    }

    private static List<AliasTerm> buildAliasTerms() {
        List<AliasTerm> terms = new ArrayList<>();
        for (int e = 0; e < ERA_ALIASES.length; e++) {
            for (String alias : ERA_ALIASES[e]) {
                terms.add(new AliasTerm(alias, e));
            }
        }
        terms.sort((a, b) -> Integer.compare(b.alias.length(), a.alias.length()));
        return terms;
    }

    private static int mainTypeCode(String type) {
        if (type == null) return MAIN_TYPES.length - 1;
        for (int i = 0; i < MAIN_TYPES.length; i++) {
            if (type.contains(MAIN_TYPES[i])) return i;
        }
        if (type.contains("近现代")) return 4;
        if (type.contains("石窟")) return 3;
        return MAIN_TYPES.length - 1;
    }

    private static int fineTypeCode(String name) {
        if (name == null) return FINE_TYPES.length;
        for (int i = 0; i < FINE_TYPES.length; i++) {
            if (name.contains(FINE_TYPES[i])) return i;
        }
        return FINE_TYPES.length;
    }

    private static int functionCode(String name, String type) {
        String text = (name == null ? "" : name) + "|" + (type == null ? "" : type);
        for (int i = 0; i < FUNCTION_KEYWORDS.length; i++) {
            for (String kw : FUNCTION_KEYWORDS[i]) {
                if (text.contains(kw)) return i;
            }
        }
        return FUNCTIONS.length - 1;
    }

    /**
     * 聚落层级：3 = 市辖区（城市建成区），2 = 县级市，1 = 县/旗。
     * 用以刻画遗产点所处行政层级，反映“城—郊—乡”的空间分布差异。
     */
    private static int settlementLevel(String city, String county) {
        String value = county == null ? "" : county.trim();
        if (value.contains("区")) return 3;
        if (value.contains("市")) return 2;
        if (value.contains("县") || value.contains("旗")) return 1;
        return 2;
    }

    private static int protectionLevel(String batch) {
        if (batch == null) return 8;
        String[] cn = {"一", "二", "三", "四", "五", "六", "七", "八"};
        for (int i = 0; i < cn.length; i++) {
            if (batch.contains("第" + cn[i] + "批")) return i + 1;
        }
        return 8;
    }

    private static boolean isWorldHeritage(String name) {
        if (name == null) return false;
        for (String kw : WORLD_HERITAGE) {
            if (name.contains(kw)) return true;
        }
        return false;
    }

    /** 省份全称 → 简称（用于预算、文化圈层匹配）。 */
    public static String shortProvince(String fullName) {
        if (fullName == null) return "";
        String name = fullName.trim();
        if (name.startsWith("内蒙古")) return "内蒙古";
        if (name.startsWith("黑龙江")) return "黑龙江";
        if (name.startsWith("新疆")) return "新疆";
        if (name.startsWith("西藏")) return "西藏";
        if (name.startsWith("宁夏")) return "宁夏";
        if (name.startsWith("广西")) return "广西";
        if (name.startsWith("香港")) return "香港";
        if (name.startsWith("澳门")) return "澳门";
        if (name.length() >= 2) {
            char last = name.charAt(name.length() - 1);
            if (last == '省' || last == '市') return name.substring(0, name.length() - 1);
        }
        return name;
    }

    public static String[] eraNames() {
        return Arrays.copyOf(ERAS, ERAS.length);
    }

    /** 功能属性名称（宗教祭祀、宫殿官署……）。 */
    public static String functionName(String name, String type) {
        return FUNCTIONS[functionCode(name, type)];
    }

    /** 是否属于知名世界文化遗产关联点（用于画像统计与 AI 解读）。 */
    public static boolean worldHeritage(String name) {
        return isWorldHeritage(name);
    }

    /** 主类型名称，未知时返回“其他”。 */
    public static String mainTypeName(String type) {
        if (type == null) return "其他";
        int code = mainTypeCode(type);
        return code >= 0 && code < MAIN_TYPES.length ? MAIN_TYPES[code] : "其他";
    }

    private static double safe(Double value) {
        return value == null || value.isNaN() ? 0.0 : value;
    }

    private static double clamp(double v) {
        if (Double.isNaN(v)) return 0.0;
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static final class AliasTerm {
        final String alias;
        final int era;

        AliasTerm(String alias, int era) {
            this.alias = alias;
            this.era = era;
        }
    }

    /** 起始朝代 + 跨度。 */
    public static final class EraSpan {
        public final double start;
        public final int length;

        EraSpan(double start, int length) {
            this.start = start;
            this.length = length;
        }

        public String label() {
            int idx = (int) Math.round(start);
            if (idx >= ERAS.length) return "近现代";
            return ERAS[idx];
        }
    }
}
