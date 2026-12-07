package org.jeecg.modules.app.service.impl;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.bean.vo.item.TreasureNearbyVO;
import org.jeecg.modules.app.entity.ItemInfo;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.service.IAppUserService;
import org.jeecg.modules.app.service.IItemInfoService;
import org.jeecg.modules.app.service.ITreasureNearbyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 藏宝图附近清单服务实现：
 * 清单数据 = 官方发放账号名下的藏宝图物品（fields 含藏宝状态元素 34），
 * 定位信息存于 fields 元素 18（content.latitude/longitude/address），
 * 距离在内存中按 Haversine 计算后过滤排序（藏宝图量级小，无需空间索引）。
 */
@Slf4j
@Service
public class TreasureNearbyServiceImpl implements ITreasureNearbyService {

    /** 官方发放账号（tbl_user.username，由种子 SQL 创建） */
    public static final String OFFICIAL_USERNAME = "treasure_official";

    private static final double EARTH_RADIUS_M = 6371000.0;

    @Autowired
    private IAppUserService appUserService;

    @Autowired
    private IItemInfoService itemInfoService;

    @Override
    public IPage<TreasureNearbyVO> nearby(double latitude, double longitude, double radiusKm, int page, int size) {
        AppUser official = appUserService.getOne(
                new QueryWrapper<AppUser>().eq("username", OFFICIAL_USERNAME).last("LIMIT 1"), false);
        if (official == null) {
            log.warn("[TreasureNearby] 官方发放账号不存在（username={}），请先执行种子 SQL", OFFICIAL_USERNAME);
            return new Page<>(page, size, 0);
        }

        List<ItemInfo> items = itemInfoService.list(new QueryWrapper<ItemInfo>()
                .eq("user_id", official.getId())
                .eq("status", 1)
                .and(w -> w.like("fields", "\"element\":34")
                        .or()
                        .like("fields", "\"element\": 34")));

        double maxDistanceM = radiusKm * 1000.0;
        List<TreasureNearbyVO> matched = new ArrayList<>();
        for (ItemInfo item : items) {
            TreasureNearbyVO vo = parseItem(item, latitude, longitude);
            if (vo != null && vo.getDistanceM() != null && vo.getDistanceM() <= maxDistanceM) {
                matched.add(vo);
            }
        }
        matched.sort(Comparator.comparing(TreasureNearbyVO::getDistanceM));

        Page<TreasureNearbyVO> result = new Page<>(page, size, matched.size());
        int from = Math.min((page - 1) * size, matched.size());
        int to = Math.min(from + size, matched.size());
        result.setRecords(new ArrayList<>(matched.subList(from, to)));
        return result;
    }

    /** 解析物品 fields（元素 18 定位 / 元素 34 状态），计算与查询点距离 */
    private TreasureNearbyVO parseItem(ItemInfo item, double latitude, double longitude) {
        try {
            JSONArray fields = JSON.parseArray(item.getFields());
            if (fields == null) {
                return null;
            }
            BigDecimal lat = null;
            BigDecimal lng = null;
            String address = "";
            int status = 0;
            for (int i = 0; i < fields.size(); i++) {
                JSONObject field = fields.getJSONObject(i);
                if (field == null) {
                    continue;
                }
                Integer element = field.getInteger("element");
                JSONObject content = field.getJSONObject("content");
                if (content == null) {
                    continue;
                }
                if (element != null && element == 18) {
                    lat = content.getBigDecimal("latitude");
                    lng = content.getBigDecimal("longitude");
                    address = content.getString("address");
                    if ((address == null || address.isEmpty()) && content.getString("title") != null) {
                        address = content.getString("title");
                    }
                } else if (element != null && element == 34) {
                    status = "1".equals(String.valueOf(content.get("value"))) ? 1 : 0;
                }
            }
            if (lat == null || lng == null) {
                return null;
            }
            long distanceM = haversineM(latitude, longitude, lat.doubleValue(), lng.doubleValue());
            return new TreasureNearbyVO()
                    .setItemId(String.valueOf(item.getId()))
                    .setName(item.getName())
                    .setLevel(item.getLevel())
                    .setCover(item.getIcon())
                    .setStatus(status)
                    .setStatusText(status == 1 ? "已挖宝" : "未挖宝")
                    .setLatitude(lat)
                    .setLongitude(lng)
                    .setAddress(address)
                    .setDescription(item.getDescription())
                    .setDistanceM(distanceM);
        } catch (Exception e) {
            log.warn("[TreasureNearby] fields 解析失败 itemId={}", item.getId(), e);
            return null;
        }
    }

    /** Haversine 球面距离（米） */
    private long haversineM(double lat1, double lon1, double lat2, double lon2) {
        double rad = Math.PI / 180.0;
        double dLat = (lat2 - lat1) * rad;
        double dLon = (lon2 - lon1) * rad;
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return Math.round(EARTH_RADIUS_M * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a)));
    }
}
