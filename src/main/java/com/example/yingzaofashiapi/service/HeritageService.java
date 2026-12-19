package com.example.yingzaofashiapi.service;

import com.example.yingzaofashiapi.Repository.HeritageRepository;
import com.example.yingzaofashiapi.clustering.FeatureSpace;
import com.example.yingzaofashiapi.dao.HeritageDetailDTO;
import com.example.yingzaofashiapi.dao.HeritagePointDTO;
import com.example.yingzaofashiapi.entity.Heritage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 遗产数据读取服务：统一完成实体到视图对象的转换与经纬度容错。
 */
@Service
@RequiredArgsConstructor
public class HeritageService {

    private final HeritageRepository heritageRepository;

    /** 按“起始时代”查询（与仪表盘、演化分析统一口径；“中华人民共和国”走专用查询）。 */
    public List<HeritagePointDTO> findPointsByPeriod(String period) {
        List<Heritage> list;
        if ("中华人民共和国".equals(period)) {
            list = heritageRepository.findModernChinaHeritage();
        } else {
            List<Heritage> matched = new ArrayList<>();
            for (Heritage h : heritageRepository.findAll()) {
                if (FeatureSpace.inEra(h.getPeriod(), period)) matched.add(h);
            }
            list = matched;
        }
        return toPoints(list);
    }

    /** 全量遗产点（仅保留坐标有效的记录），供地图与聚类使用。 */
    public List<HeritagePointDTO> getAllHeritagePoints() {
        return toPoints(heritageRepository.findAll());
    }

    /** 某省遗产清单（含分类号、地址、批次等完整字段）。 */
    public List<HeritageDetailDTO> findDetailByProvince(String province) {
        return toDetails(heritageRepository.findDetailByProvince(province));
    }

    /** 全国遗产清单（全国查询弹窗使用）。 */
    public List<HeritageDetailDTO> findAllDetails() {
        return toDetails(heritageRepository.findAllDetails());
    }

    private List<HeritageDetailDTO> toDetails(List<Object[]> rows) {
        List<HeritageDetailDTO> result = new ArrayList<>();
        for (Object[] row : rows) {
            HeritageDetailDTO item = new HeritageDetailDTO(
                    str(row[0]), str(row[1]), str(row[2]), str(row[3]), str(row[4]),
                    str(row[5]), str(row[6]), str(row[7]), str(row[8]),
                    FeatureSpace.eraIndex(str(row[2])));
            result.add(item);
        }
        return result;
    }

    private List<HeritagePointDTO> toPoints(List<Heritage> list) {
        List<HeritagePointDTO> points = new ArrayList<>(list.size());
        for (Heritage h : list) {
            Double lng = parse(h.getLongitude());
            Double lat = parse(h.getLatitude());
            if (lng == null || lat == null) continue;
            if (lng < 70 || lng > 140 || lat < 0 || lat > 60) continue;
            HeritagePointDTO p = new HeritagePointDTO();
            p.setId(h.getId());
            p.setName(h.getName());
            p.setPeriod(h.getPeriod());
            p.setType(h.getType());
            p.setProvince(h.getProvince());
            p.setCity(h.getCity());
            p.setCounty(h.getCounty());
            p.setBatch(h.getBatch());
            p.setLng(lng);
            p.setLat(lat);
            points.add(p);
        }
        return points;
    }

    private static Double parse(String value) {
        if (value == null) return null;
        String text = value.trim();
        if (text.isEmpty()) return null;
        try {
            double v = Double.parseDouble(text);
            return Double.isNaN(v) ? null : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString();
    }
}
