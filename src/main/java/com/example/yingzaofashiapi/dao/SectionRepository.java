package com.example.yingzaofashiapi.dao;

import com.example.yingzaofashiapi.entity.Section;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SectionRepository extends JpaRepository<Section, Long> {

    /** 按章节查询正文，按排序字段升序。 */
    List<Section> findByChapterIdOrderBySortAsc(Long chapterId);

    /** 统计某章节下的正文条目数。 */
    long countByChapterId(Long chapterId);
}
