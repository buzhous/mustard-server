package org.jeecg.modules.admin.controller.ruins;

import cn.hutool.core.util.IdUtil;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.admin.bean.RuinsOfficialItemReq;
import org.jeecg.modules.admin.mapper.RuinsOfficialMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 官方物品管理（后台运营管理-官方物品管理）：官方建档 → 丢弃殷墟 → 收回/删除。
 * 逻辑与用户物品管理一致：官方物品 = 殷墟官方账号（tbl_user.username=ruins_official，
 * 种子 SQL 创建，含头像）名下三表建档；丢弃 = 丢入殷墟（复制写入 tbl_item_ruins，
 * status=0 待拾取，官方免审 audit_status=1 自动过审），广场可见可拾取；
 * 收回 = 在架记录置已下架；删除 = 清理官方账号名下三表记录。
 */
@Slf4j
@RestController
@RequestMapping("/ruins/admin/official/item")
@Tag(name = "官方物品管理")
public class ItemRuinsOfficialController {

    private static final String DEFAULT_TAG_COLOR = "#1FDC70";

    @Autowired
    private RuinsOfficialMapper ruinsOfficialMapper;

    @Operation(summary = "官方建档物品（殷墟官方账号名下建档，未丢弃）")
    @PostMapping("/add")
    public Result<?> add(@RequestBody RuinsOfficialItemReq req) {
        if (req == null || !StringUtils.hasText(req.getName())) {
            return Result.error("请填写物品名称");
        }
        String officialUserId = ruinsOfficialMapper.findOfficialUserId();
        if (!StringUtils.hasText(officialUserId)) {
            return Result.error("殷墟官方账号不存在，请先执行官方账号种子 SQL（tbl_user ruins_official）");
        }

        int level = req.getLevel() == null ? 1 : Math.max(1, Math.min(5, req.getLevel()));
        BigDecimal price = req.getPrice() == null ? BigDecimal.ZERO : req.getPrice().max(BigDecimal.ZERO);
        String locationError = validateLocation(req);
        if (locationError != null) {
            return Result.error(locationError);
        }
        String icon = StringUtils.hasText(req.getCoverUrl())
                ? req.getCoverUrl().split(",")[0].trim()
                : "other";
        String tags = buildTags(req.getTags());
        String fields = buildFields(req, level, icon);

        String oriId = IdUtil.getSnowflakeNextIdStr();
        String itemId = IdUtil.getSnowflakeNextIdStr();
        String inventoryId = IdUtil.getSnowflakeNextIdStr();
        String syncId = IdUtil.getSnowflakeNextIdStr();

        // 三表顺序落库（低频后台操作；失败按 itemId 清理即可）
        ruinsOfficialMapper.insertInventory(inventoryId, officialUserId, itemId);
        try {
            ruinsOfficialMapper.insertItemSync(syncId, officialUserId, oriId, itemId, inventoryId,
                    req.getName(), icon, level, price, req.getDescription(), tags, fields);
            ruinsOfficialMapper.insertItemInfo(itemId, officialUserId, oriId,
                    req.getName(), icon, level, price, req.getDescription(), tags, fields);
        } catch (Exception e) {
            log.error("[RuinsOfficial] 官方建档失败 itemId={}", itemId, e);
            throw e;
        }
        return Result.OK("官方物品建档成功，可丢弃到殷墟", Map.of("itemId", itemId));
    }

    @Operation(summary = "官方物品分页列表（含丢弃状态/拾取统计/定位地址，支持名称/等级/状态过滤）")
    @GetMapping("/list")
    public Result<?> list(@RequestParam(defaultValue = "1") Integer pageNo,
                          @RequestParam(defaultValue = "10") Integer pageSize,
                          @RequestParam(required = false) String keyword,
                          @RequestParam(required = false) Integer level,
                          @RequestParam(required = false) Integer shelfStatus) {
        String officialUserId = ruinsOfficialMapper.findOfficialUserId();
        Map<String, Object> data = new HashMap<>();
        if (!StringUtils.hasText(officialUserId)) {
            data.put("records", List.of());
            data.put("total", 0L);
            return Result.ok(data);
        }
        int size = Math.max(1, Math.min(100, pageSize));
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : null;
        List<Map<String, Object>> records = ruinsOfficialMapper.listLibrary(
                officialUserId, kw, level, shelfStatus, (Math.max(1, pageNo) - 1) * size, size);
        records.forEach(this::fillDisplay);
        data.put("records", records);
        data.put("total", ruinsOfficialMapper.countLibrary(officialUserId, kw, level, shelfStatus));
        return Result.ok(data);
    }

    @Operation(summary = "编辑官方物品（同步官方账号三表与在殷墟待拾取记录展示）")
    @PutMapping("/edit")
    public Result<?> edit(@RequestBody RuinsOfficialItemReq req) {
        if (req == null || !StringUtils.hasText(req.getItemId())) {
            return Result.error("缺少物品 ID");
        }
        if (!StringUtils.hasText(req.getName())) {
            return Result.error("请填写物品名称");
        }
        String locationError = validateLocation(req);
        if (locationError != null) {
            return Result.error(locationError);
        }
        String officialUserId = ruinsOfficialMapper.findOfficialUserId();
        if (!StringUtils.hasText(officialUserId)) {
            return Result.error("殷墟官方账号不存在，请先执行官方账号种子 SQL（tbl_user ruins_official）");
        }
        Map<String, Object> item = ruinsOfficialMapper.selectLibraryItem(req.getItemId(), officialUserId);
        if (item == null) {
            return Result.error("官方物品不存在或已删除");
        }
        String oriId = String.valueOf(item.get("oriId"));
        int level = req.getLevel() == null ? 1 : Math.max(1, Math.min(5, req.getLevel()));
        BigDecimal price = req.getPrice() == null ? BigDecimal.ZERO : req.getPrice().max(BigDecimal.ZERO);
        String icon = StringUtils.hasText(req.getCoverUrl())
                ? req.getCoverUrl().split(",")[0].trim()
                : "other";
        String name = req.getName().trim();
        String description = req.getDescription() == null ? "" : req.getDescription().trim();
        String tags = buildTags(req.getTags());
        String fields = buildFields(req, level, icon);
        // 三处同步：主档 + 同步行 + 在殷墟待拾取记录（定位传 null 即清空=不再参与附近）
        ruinsOfficialMapper.updateItemInfo(officialUserId, req.getItemId(), name, icon, level, price, description, tags, fields);
        ruinsOfficialMapper.updateItemSync(officialUserId, req.getItemId(), name, icon, level, price, description, tags, fields);
        ruinsOfficialMapper.updateRuinsActive(oriId, name, icon, level, price, description, tags, fields,
                req.getLatitude(), req.getLongitude());
        return Result.ok("编辑成功，已在殷墟的物品展示同步更新");
    }

    @Operation(summary = "丢弃殷墟（丢入殷墟广场待拾取，官方免审直接可见）")
    @PutMapping("/shelf")
    public Result<?> shelf(@RequestParam(name = "itemId") String itemId) {
        String officialUserId = ruinsOfficialMapper.findOfficialUserId();
        if (!StringUtils.hasText(officialUserId)) {
            return Result.error("殷墟官方账号不存在，请先执行官方账号种子 SQL（tbl_user ruins_official）");
        }
        Map<String, Object> item = ruinsOfficialMapper.selectLibraryItem(itemId, officialUserId);
        if (item == null) {
            return Result.error("官方物品不存在或已删除");
        }
        String oriId = String.valueOf(item.get("oriId"));
        if (ruinsOfficialMapper.countActiveShelf(oriId) > 0) {
            return Result.error("该物品已在殷墟（待拾取），请先收回再丢弃");
        }
        long quantity = item.get("quantity") == null ? 1L : toLong(item.get("quantity"), 1L);
        BigDecimal[] location = parseLocation(str(item.get("fields")));
        ruinsOfficialMapper.insertRuinsShelf(IdUtil.getSnowflakeNextIdStr(), oriId, itemId, officialUserId,
                str(item.get("name")), str(item.get("icon")),
                (int) quantity, (int) toLong(item.get("level"), 1L),
                toDecimal(item.get("price")), str(item.get("description")),
                str(item.get("fields")), str(item.get("extendData")), str(item.get("tags")),
                location == null ? null : location[0], location == null ? null : location[1]);
        return Result.ok("丢弃成功，物品已丢入殷墟广场（App 可见可拾取）");
    }

    @Operation(summary = "收回（仅在殷墟待拾取记录可收回，收回后广场不可见）")
    @PutMapping("/offShelf")
    public Result<?> offShelf(@RequestParam(name = "itemId") String itemId) {
        String officialUserId = ruinsOfficialMapper.findOfficialUserId();
        if (!StringUtils.hasText(officialUserId)) {
            return Result.error("殷墟官方账号不存在");
        }
        Map<String, Object> item = ruinsOfficialMapper.selectLibraryItem(itemId, officialUserId);
        if (item == null) {
            return Result.error("官方物品不存在或已删除");
        }
        int rows = ruinsOfficialMapper.offShelfByOriId(String.valueOf(item.get("oriId")));
        if (rows == 0) {
            return Result.error("该物品当前不在殷墟（无待拾取记录）");
        }
        return Result.ok("收回成功，广场已隐藏该物品");
    }

    @Operation(summary = "删除官方物品（在殷墟的物品一并撤回广场记录，删除库内三表记录）")
    @DeleteMapping("/delete")
    public Result<?> delete(@RequestParam(name = "itemId") String itemId) {
        String officialUserId = ruinsOfficialMapper.findOfficialUserId();
        if (!StringUtils.hasText(officialUserId)) {
            return Result.error("殷墟官方账号不存在");
        }
        Map<String, Object> item = ruinsOfficialMapper.selectLibraryItem(itemId, officialUserId);
        if (item == null) {
            return Result.error("官方物品不存在或已删除");
        }
        String oriId = String.valueOf(item.get("oriId"));
        // 级联撤回：在殷墟的待拾取记录一并下架（撤回亦可单独在「殷墟管理」操作）
        ruinsOfficialMapper.offShelfByOriId(oriId);
        ruinsOfficialMapper.deleteInventory(itemId, officialUserId);
        ruinsOfficialMapper.deleteItemSync(itemId, officialUserId);
        ruinsOfficialMapper.deleteItemInfo(itemId, officialUserId);
        return Result.ok("删除成功，在殷墟的物品已一并撤回");
    }

    /** 定位校验：纬经度必须成对提供（建档/编辑共用），合法返回 null */
    private String validateLocation(RuinsOfficialItemReq req) {
        boolean hasLat = req.getLatitude() != null;
        boolean hasLng = req.getLongitude() != null;
        if (hasLat != hasLng) {
            return "定位纬度与经度必须成对填写（或都不填）";
        }
        if (hasLat && (req.getLatitude().doubleValue() < -90 || req.getLatitude().doubleValue() > 90)) {
            return "纬度范围 -90 ~ 90";
        }
        if (hasLng && (req.getLongitude().doubleValue() < -180 || req.getLongitude().doubleValue() > 180)) {
            return "经度范围 -180 ~ 180";
        }
        return null;
    }

    /** fields JSON 构造（名称2/等级4/描述8/图片12/定位18可选，与用户物品元素口径一致） */
    private String buildFields(RuinsOfficialItemReq req, int level, String icon) {
        JSONArray fields = new JSONArray();
        fields.add(field(2, "名称", 2, 1, new JSONObject().fluentPut("text", req.getName())));
        fields.add(field(4, "等级", 4, 1, new JSONObject().fluentPut("value", level)));
        fields.add(field(8, "描述", 15, 1, new JSONObject()
                .fluentPut("text", StringUtils.hasText(req.getDescription()) ? req.getDescription() : "")));
        JSONArray medias = new JSONArray();
        if (StringUtils.hasText(req.getCoverUrl())) {
            for (String url : req.getCoverUrl().split(",")) {
                if (StringUtils.hasText(url.trim())) {
                    JSONObject media = new JSONObject();
                    media.put("type", "image");
                    media.put("path", url.trim());
                    medias.add(media);
                }
            }
        } else {
            JSONObject media = new JSONObject();
            media.put("type", "image");
            media.put("path", icon);
            medias.add(media);
        }
        fields.add(field(12, "图片", 17, 1, new JSONObject().fluentPut("medias", medias)));
        // 定位元素18（可选）：content {latitude, longitude, address}；
        // 上架殷墟时解析该元素写 ruins 定位列，参与 App「附近」检索
        if (req.getLatitude() != null && req.getLongitude() != null) {
            fields.add(field(18, "定位", 18, 1, new JSONObject()
                    .fluentPut("latitude", req.getLatitude())
                    .fluentPut("longitude", req.getLongitude())
                    .fluentPut("address", StringUtils.hasText(req.getAddress()) ? req.getAddress() : "")));
        }
        return fields.toJSONString();
    }

    private JSONObject field(int element, String name, int sort, int visible, JSONObject content) {
        return new JSONObject()
                .fluentPut("element", element)
                .fluentPut("name", name)
                .fluentPut("sort", sort)
                .fluentPut("visible", visible)
                .fluentPut("content", content);
    }

    /** 从 fields JSON 解析定位元素18（官方建档写入），返回 [纬度, 经度]，无定位返回 null */
    private BigDecimal[] parseLocation(String fields) {
        if (!StringUtils.hasText(fields)) {
            return null;
        }
        try {
            JSONArray arr = com.alibaba.fastjson.JSON.parseArray(fields);
            if (arr == null) {
                return null;
            }
            for (int i = 0; i < arr.size(); i++) {
                JSONObject f = arr.getJSONObject(i);
                if (f != null && Integer.valueOf(18).equals(f.getInteger("element"))) {
                    JSONObject content = f.getJSONObject("content");
                    BigDecimal lat = content == null ? null : content.getBigDecimal("latitude");
                    BigDecimal lng = content == null ? null : content.getBigDecimal("longitude");
                    if (lat != null && lng != null) {
                        return new BigDecimal[]{lat, lng};
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[RuinsOfficial] fields 定位元素解析失败", e);
        }
        return null;
    }

    /** 从 fields JSON 解析定位元素18 的地址说明（无定位返回空串） */
    private String parseLocationAddress(String fields) {
        if (!StringUtils.hasText(fields)) {
            return "";
        }
        try {
            JSONArray arr = com.alibaba.fastjson.JSON.parseArray(fields);
            if (arr == null) {
                return "";
            }
            for (int i = 0; i < arr.size(); i++) {
                JSONObject f = arr.getJSONObject(i);
                if (f != null && Integer.valueOf(18).equals(f.getInteger("element"))) {
                    JSONObject content = f.getJSONObject("content");
                    String address = content == null ? null : content.getString("address");
                    return address == null ? "" : address;
                }
            }
        } catch (Exception ignored) {
            // 非法 JSON 按无定位处理
        }
        return "";
    }

    /** 标签落库：逗号分隔名称 → ElementTagVO 风格 JSON [{id,name,color,sort}]（App 广场渲染彩色标签） */
    private String buildTags(String tagsInput) {
        JSONArray tags = new JSONArray();
        if (StringUtils.hasText(tagsInput)) {
            int sort = 0;
            for (String name : tagsInput.split(",")) {
                if (StringUtils.hasText(name.trim())) {
                    tags.add(new JSONObject()
                            .fluentPut("id", IdUtil.getSnowflakeNextIdStr())
                            .fluentPut("name", name.trim())
                            .fluentPut("color", DEFAULT_TAG_COLOR)
                            .fluentPut("sort", sort++));
                }
            }
        }
        return tags.toJSONString();
    }

    /** 列表展示补充：丢弃状态 + 拾取统计 + 标签名文本 + 定位地址（fields 元素18） */
    private void fillDisplay(Map<String, Object> record) {
        long activeShelfCount = toLong(record.get("activeShelfCount"), 0L);
        long pickedCount = toLong(record.get("pickedCount"), 0L);
        record.put("shelfStatus", activeShelfCount > 0 ? 1 : 0);
        record.put("shelfStatusText", activeShelfCount > 0 ? "在殷墟待拾取" : "未丢弃");
        record.put("pickedCount", pickedCount);
        // 定位地址：解析 fields 元素18（建档时写入），无定位返回空串
        String locationText = "";
        BigDecimal[] location = parseLocation(str(record.get("fields")));
        if (location != null) {
            record.put("latitude", location[0]);
            record.put("longitude", location[1]);
            locationText = parseLocationAddress(str(record.get("fields")));
        }
        record.put("locationText", locationText);
        record.remove("fields");
        Object tags = record.get("tags");
        if (tags != null && StringUtils.hasText(String.valueOf(tags))) {
            try {
                JSONArray arr = com.alibaba.fastjson.JSON.parseArray(String.valueOf(tags));
                StringBuilder names = new StringBuilder();
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject tag = arr.getJSONObject(i);
                    if (tag != null && StringUtils.hasText(tag.getString("name"))) {
                        if (names.length() > 0) {
                            names.append("，");
                        }
                        names.append(tag.getString("name"));
                    }
                }
                record.put("tagsText", names.toString());
            } catch (Exception ignored) {
                record.put("tagsText", "");
            }
        } else {
            record.put("tagsText", "");
        }
        record.remove("tags");
    }

    private long toLong(Object value, long fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private BigDecimal toDecimal(Object value) {
        if (value == null || !StringUtils.hasText(String.valueOf(value))) {
            return BigDecimal.ZERO;
        }
        try {
            return new BigDecimal(String.valueOf(value));
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
