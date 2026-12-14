package com.example.yingzaofashiapi.controller;

import com.example.yingzaofashiapi.dao.AiAnswerDTO;
import com.example.yingzaofashiapi.service.AiService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 助手接口：DeepSeek 大模型 + 本地遗产数据，返回结构化答复。
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiController {

    private final AiService aiService;

    @PostMapping("/chat")
    public AiAnswerDTO chat(@RequestBody Map<String, Object> payload) {
        String message = payload.get("message") == null ? "" : String.valueOf(payload.get("message"));
        return aiService.chat(message, history(payload.get("history")));
    }

    /** 返回模型配置状态，前端可用于提示“离线兜底模式”。 */
    @GetMapping("/status")
    public Map<String, Object> status() {
        return aiService.status();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, String>> history(Object raw) {
        List<Map<String, String>> history = new ArrayList<>();
        if (!(raw instanceof List)) return history;
        for (Object item : (List<Object>) raw) {
            if (!(item instanceof Map)) continue;
            Map<String, Object> map = (Map<String, Object>) item;
            Map<String, String> turn = new LinkedHashMap<>();
            turn.put("role", map.get("role") == null ? "user" : String.valueOf(map.get("role")));
            turn.put("content", map.get("content") == null ? "" : String.valueOf(map.get("content")));
            history.add(turn);
        }
        return history;
    }
}
