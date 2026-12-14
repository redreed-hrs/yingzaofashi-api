package com.example.yingzaofashiapi.service;

import com.example.yingzaofashiapi.dao.ChapterRepository;
import com.example.yingzaofashiapi.dao.ChapterWithCountDTO;
import com.example.yingzaofashiapi.dao.SectionRepository;
import com.example.yingzaofashiapi.entity.Chapter;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ChapterService {

    private final ChapterRepository chapterRepository;
    private final SectionRepository sectionRepository;

    /** 章节列表 + 每章正文条目数（数字阅读目录使用）。 */
    @Cacheable(value = "chaptersWithCount", key = "#bookId")
    public List<ChapterWithCountDTO> getChaptersWithCountByBookId(Long bookId) {
        List<Chapter> chapters = chapterRepository.findByBookIdOrderBySortAsc(bookId);
        return chapters.stream()
                .map(chapter -> new ChapterWithCountDTO(chapter, sectionRepository.countByChapterId(chapter.getId())))
                .collect(Collectors.toList());
    }
}
