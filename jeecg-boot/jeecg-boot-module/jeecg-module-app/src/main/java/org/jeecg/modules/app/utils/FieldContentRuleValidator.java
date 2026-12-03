package org.jeecg.modules.app.utils;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.app.bean.enums.FieldMediaType;
import org.jeecg.modules.app.bean.enums.FieldSlotItemType;
import org.jeecg.modules.app.bean.enums.FieldSlotKeys;
import org.jeecg.modules.app.bean.enums.FieldSlotType;

import java.math.BigDecimal;

/**
 * 字段内容规则（content_rule / attributes）保存校验器：
 * <ul>
 *   <li>content_rule 为 NULL 合法（未配置）；空对象 {} 拒绝保存（避免假规则）；</li>
 *   <li>必须包含非空 slots；槽位名 ∈ {@link FieldSlotKeys}、type ∈ {@link FieldSlotType}；</li>
 *   <li>约束键必须落在本类型归属矩阵内（{@link FieldSlotType#getAllowedConstraints()}），未知键拒绝；</li>
 *   <li>array 必带合法 item ∈ {@link FieldSlotItemType}，mediaTypes 仅 item=media 且值 ∈ {@link FieldMediaType}；</li>
 *   <li>数值约束范围校验：min ≤ max、maxLength ≥ 0、maxCount ≥ 1、decimalScale 0~6、pastYears/futureYears ≥ 0；</li>
 *   <li>attributes 非空时必须是 JSON object（自由扩展袋，键值按约定消费，仅此一项校验）。</li>
 * </ul>
 * fail-fast：保存路径抛 IllegalArgumentException，无端内置兜底；启动对账复用本类做全量体检。
 */
public final class FieldContentRuleValidator {

    private FieldContentRuleValidator() {
    }

    /** 校验 content_rule 与 attributes（均允许 NULL），违规抛 IllegalArgumentException */
    public static void validate(Integer element, String contentRule, String attributes) {
        validateContentRule(element, contentRule);
        validateAttributes(element, attributes);
    }

    // ==================== content_rule ====================

    private static void validateContentRule(Integer element, String contentRule) {
        if (contentRule == null || contentRule.isBlank()) {
            return; // NULL = 未配置，合法
        }
        JSONObject root = parseObject(element, contentRule, "content_rule");
        if (root.isEmpty()) {
            throw fail(element, "content_rule 不允许空对象 {}（未配置请置 NULL）");
        }
        JSONObject slots = root.getJSONObject("slots");
        if (slots == null || slots.isEmpty()) {
            throw fail(element, "content_rule 必须包含非空 slots");
        }
        for (String slotKey : slots.keySet()) {
            if (!FieldSlotKeys.ALL.contains(slotKey)) {
                throw fail(element, "槽位名 " + slotKey + " 不在 SlotKeys 词表内");
            }
            JSONObject slot = slots.getJSONObject(slotKey);
            if (slot == null || slot.isEmpty()) {
                throw fail(element, "槽位 " + slotKey + " 定义不能为空");
            }
            String typeCode = slot.getString("type");
            FieldSlotType type = FieldSlotType.of(typeCode);
            if (type == null) {
                throw fail(element, "槽位 " + slotKey + " 的 type " + typeCode + " 不在 SlotType 词表内");
            }
            validateConstraints(element, slotKey, type, slot);
        }
    }

    /** 约束键归属矩阵 + 数值范围校验 */
    private static void validateConstraints(Integer element, String slotKey, FieldSlotType type, JSONObject slot) {
        for (String key : slot.keySet()) {
            if (!"type".equals(key) && !type.getAllowedConstraints().contains(key)) {
                throw fail(element, "槽位 " + slotKey + " 的约束键 " + key + " 不属于类型 " + type.getCode());
            }
        }
        switch (type) {
            case STRING, URL -> {
                Integer maxLength = optionalInt(element, slotKey, slot, "maxLength");
                if (maxLength != null && maxLength < 0) {
                    throw fail(element, "槽位 " + slotKey + " maxLength 必须 ≥ 0");
                }
                Integer minLines = optionalInt(element, slotKey, slot, "minLines");
                if (minLines != null && minLines < 1) {
                    throw fail(element, "槽位 " + slotKey + " minLines 必须 ≥ 1");
                }
            }
            case NUMBER -> {
                BigDecimal min = optionalDecimal(element, slotKey, slot, "min");
                BigDecimal max = optionalDecimal(element, slotKey, slot, "max");
                if (min != null && max != null && min.compareTo(max) > 0) {
                    throw fail(element, "槽位 " + slotKey + " min 不能大于 max");
                }
                Integer decimalScale = optionalInt(element, slotKey, slot, "decimalScale");
                if (decimalScale != null && (decimalScale < 0 || decimalScale > 6)) {
                    throw fail(element, "槽位 " + slotKey + " decimalScale 必须在 0~6");
                }
            }
            case INT -> {
                Integer min = optionalInt(element, slotKey, slot, "min");
                Integer max = optionalInt(element, slotKey, slot, "max");
                if (min != null && max != null && min > max) {
                    throw fail(element, "槽位 " + slotKey + " min 不能大于 max");
                }
            }
            case DATE, DATERANGE -> {
                for (String key : new String[]{"pastYears", "futureYears"}) {
                    Integer years = optionalInt(element, slotKey, slot, key);
                    if (years != null && years < 0) {
                        throw fail(element, "槽位 " + slotKey + " " + key + " 必须 ≥ 0");
                    }
                }
            }
            case ARRAY -> {
                String item = slot.getString("item");
                if (FieldSlotItemType.of(item) == null) {
                    throw fail(element, "槽位 " + slotKey + " array 必带合法 item（string/media/attribute）");
                }
                Integer maxCount = optionalInt(element, slotKey, slot, "maxCount");
                if (maxCount != null && maxCount < 1) {
                    throw fail(element, "槽位 " + slotKey + " maxCount 必须 ≥ 1");
                }
                JSONArray mediaTypes = slot.getJSONArray("mediaTypes");
                if (mediaTypes != null) {
                    if (!FieldSlotItemType.MEDIA.getCode().equals(item)) {
                        throw fail(element, "槽位 " + slotKey + " mediaTypes 仅 item=media 时允许");
                    }
                    for (int i = 0; i < mediaTypes.size(); i++) {
                        String mt = mediaTypes.getString(i);
                        if (FieldMediaType.of(mt) == null) {
                            throw fail(element, "槽位 " + slotKey + " mediaTypes 含未知值 " + mt);
                        }
                    }
                }
            }
            case OBJECT -> {
                // 无约束键，归属矩阵已兜住
            }
        }
    }

    // ==================== attributes ====================

    private static void validateAttributes(Integer element, String attributes) {
        if (attributes == null || attributes.isBlank()) {
            return; // NULL = 未配置，合法
        }
        parseObject(element, attributes, "attributes"); // 仅校验为 JSON object
    }

    // ==================== 内部工具 ====================

    private static JSONObject parseObject(Integer element, String json, String label) {
        try {
            JSONObject obj = JSONObject.parseObject(json);
            if (obj == null) {
                throw fail(element, label + " 必须是 JSON object");
            }
            return obj;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw fail(element, label + " 不是合法 JSON object");
        }
    }

    private static Integer optionalInt(Integer element, String slotKey, JSONObject slot, String key) {
        Object raw = slot.get(key);
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) {
            throw fail(element, "槽位 " + slotKey + " 的 " + key + " 必须为整数");
        }
        return n.intValue();
    }

    private static BigDecimal optionalDecimal(Integer element, String slotKey, JSONObject slot, String key) {
        Object raw = slot.get(key);
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Number n)) {
            throw fail(element, "槽位 " + slotKey + " 的 " + key + " 必须为数字");
        }
        return new BigDecimal(n.toString());
    }

    private static IllegalArgumentException fail(Integer element, String message) {
        String prefix = element == null ? "" : "组件 " + element + "：";
        return new IllegalArgumentException(prefix + message);
    }
}
