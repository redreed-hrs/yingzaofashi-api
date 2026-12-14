package com.example.yingzaofashiapi.service;

import com.example.yingzaofashiapi.dao.SectionRepository;
import com.example.yingzaofashiapi.entity.Section;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class SectionService {

    private final SectionRepository sectionRepository;

    /** 按章节查询正文（题解 / 原文 / 译文）。 */
    public List<Section> getSectionsByChapterId(Long chapterId) {
        return sectionRepository.findByChapterIdOrderBySortAsc(chapterId);
    }
}
