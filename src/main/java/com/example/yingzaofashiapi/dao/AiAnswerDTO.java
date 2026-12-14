package com.example.yingzaofashiapi.dao;

import lombok.Data;

import java.util.List;

/**
 * AI 助手结构化答复。
 *
 * <p>后端把大模型返回的 JSON 归一化为固定结构，前端按“卡片 + 要点 + 条目”渲染，
 * 不再把原始文本直接塞进页面，避免格式失控。
 */
@Data
public class AiAnswerDTO {

    private String title;
    private String summary;
    /** 结构化段落：文化解读 / 旅行参考 / 数据依据 / 实用贴士。 */
    private List<Section> sections;
    /** 本地数据事实卡（由后端统计生成，保证数字可信）。 */
    private List<Fact> facts;
    /** 推荐追问。 */
    private List<String> followUps;
    /** 意图类型：travel / culture / data / general。 */
    private String mode;
    /** 是否基于本地数据回答。 */
    private Boolean grounded;
    /** 实际使用的模型名称。 */
    private String model;
    /** 耗时（毫秒）。 */
    private Long elapsedMs;

    @Data
    public static class Section {
        /** 段落标题。 */
        private String heading;
        /** 图标类型：culture / travel / data / tip。 */
        private String icon;
        /** 要点列表。 */
        private List<String> bullets;
        /** 结构化条目（场所、线路、遗产点等）。 */
        private List<Item> items;
    }

    @Data
    public static class Item {
        private String name;
        /** 辅助信息：时代 / 地点 / 类型。 */
        private String meta;
        private String desc;
    }

    @Data
    public static class Fact {
        private String label;
        private String value;
    }
}
