package com.example.yingzaofashiapi.Repository;

import com.example.yingzaofashiapi.entity.Heritage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface HeritageRepository extends JpaRepository<Heritage, Long> {

    /** 近现代遗产（时代字段为公元纪年或含“共和国”表述）。 */
    @Query(value = "SELECT * FROM heritage WHERE "
            + "period REGEXP '19[5-9][0-9]年|20[0-9]{2}年' "
            + "OR period LIKE '%中华人民共和国%' "
            + "OR period LIKE '%共和国%' "
            + "OR period LIKE '%1949年后%' "
            + "OR period LIKE '%1949年%'",
            nativeQuery = true)
    List<Heritage> findModernChinaHeritage();

    /** 某省遗产明细（省份弹窗展示）。 */
    @Query(value = "SELECT class_no, name, period, address, type, batch, province, city, county "
            + "FROM heritage WHERE province = :province", nativeQuery = true)
    List<Object[]> findDetailByProvince(@Param("province") String province);

    /** 全国遗产明细（全国查询弹窗使用；字段与省份明细一致）。 */
    @Query(value = "SELECT class_no, name, period, address, type, batch, province, city, county FROM heritage",
            nativeQuery = true)
    List<Object[]> findAllDetails();
}
