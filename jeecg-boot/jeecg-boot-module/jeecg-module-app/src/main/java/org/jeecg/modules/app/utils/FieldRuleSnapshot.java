package org.jeecg.modules.app.utils;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.parser.Feature;
import org.jeecg.modules.app.bean.enums.FieldSlotItemType;
import org.jeecg.modules.app.entity.FieldElement;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组件内容规则静态快照（规则入表的运行时读取点）：
 * {@link org.jeecg.modules.app.service.impl.BaseFieldServiceImpl} 每次 loadFromDb 后原子替换
 * 全量快照（启动对账 / 写路径刷新 / 缓存重建均经过此处），静态工具类（MIP 视图装配、校验、
 * 内容提取）经此读表，避免散落注入；DB 为唯一数据源。
 * <p>
 * 未配置 content_rule 的组件不在快照中（slots 返回空 Map，调用方按无规则兜底处理）。
 */
public final class FieldRuleSnapshot {

    /** 单槽位规则（content_rule.slots 值的强类型形态，缺失约束为 null） */
    public record SlotRule(
            String name,
            String type,
            Integer maxLength,
            Integer minLines,
            String placeholder,
            BigDecimal min,
            BigDecimal max,
            Integer decimalScale,
            Integer pastYears,
            Integer futureYears,
            String item,
            Integer maxCount,
            List<String> mediaTypes) {

        /** 数组元素是否为媒体形态（mediaTypes 仅此形态合法） */
        public boolean isMediaItem() {
            return FieldSlotItemType.MEDIA.getCode().equals(item);
        }

        /** 数组元素是否为字符串形态 */
        public boolean isStringItem() {
            return FieldSlotItemType.STRING.getCode().equals(item);
        }

        /** 数组元素是否为键值属性形态 */
        public boolean isAttributeItem() {
            return FieldSlotItemType.ATTRIBUTE.getCode().equals(item);
        }
    }

    private static volatile Map<Integer, Map<String, SlotRule>> SNAPSHOT = Map.of();

    private FieldRuleSnapshot() {
    }

    /** 全量替换快照（loadFromDb 后调用）；损坏规则跳过（启动体检已告警），不影响其余组件 */
    public static void refresh(List<FieldElement> elements) {
        if (elements == null || elements.isEmpty()) {
            SNAPSHOT = Map.of();
            return;
        }
        Map<Integer, Map<String, SlotRule>> next = new LinkedHashMap<>();
        for (FieldElement f : elements) {
            String rule = f.getContentRule();
            if (rule == null || rule.isBlank() || f.getElement() == null) {
                continue; // NULL = 未配置，合法
            }
            try {
                JSONObject root = JSON.parseObject(rule, Feature.OrderedField);
                JSONObject slots = root == null ? null : root.getJSONObject("slots");
                if (slots == null || slots.isEmpty()) {
                    continue;
                }
                Map<String, SlotRule> parsed = new LinkedHashMap<>();
                for (String name : slots.keySet()) {
                    parsed.put(name, parseSlot(name, slots.getJSONObject(name)));
                }
                next.put(f.getElement(), Collections.unmodifiableMap(parsed));
            } catch (Exception ignored) {
                // 规则损坏：跳过该组件（保存路径 fail-fast 不会写入损坏规则；此处防御直改库场景）
            }
        }
        SNAPSHOT = Collections.unmodifiableMap(next);
    }

    /** 组件槽位规则（键=槽位名，保持声明顺序；未配置规则/未知组件返回空 Map） */
    public static Map<String, SlotRule> slots(Integer element) {
        if (element == null) {
            return Map.of();
        }
        return SNAPSHOT.getOrDefault(element, Map.of());
    }

    /** 首个槽位（单槽位组件便捷读取；未配置规则返回 null） */
    public static SlotRule firstSlot(Integer element) {
        Map<String, SlotRule> slots = slots(element);
        return slots.isEmpty() ? null : slots.values().iterator().next();
    }

    // ==================== 内部解析 ====================

    private static SlotRule parseSlot(String name, JSONObject s) {
        if (s == null) {
            return new SlotRule(name, null, null, null, null, null, null, null,
                    null, null, null, null, List.of());
        }
        List<String> mediaTypes = List.of();
        var arr = s.getJSONArray("mediaTypes");
        if (arr != null) {
            mediaTypes = arr.stream().map(String::valueOf).toList();
        }
        return new SlotRule(
                name,
                s.getString("type"),
                intOf(s, "maxLength"),
                intOf(s, "minLines"),
                s.getString("placeholder"),
                decOf(s, "min"),
                decOf(s, "max"),
                intOf(s, "decimalScale"),
                intOf(s, "pastYears"),
                intOf(s, "futureYears"),
                s.getString("item"),
                intOf(s, "maxCount"),
                mediaTypes);
    }

    private static Integer intOf(JSONObject s, String key) {
        Object v = s.get(key);
        return v instanceof Number n ? n.intValue() : null;
    }

    private static BigDecimal decOf(JSONObject s, String key) {
        Object v = s.get(key);
        return v instanceof Number n ? new BigDecimal(n.toString()) : null;
    }
}
