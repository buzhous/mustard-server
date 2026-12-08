package org.jeecg.modules.app.mip;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.app.utils.FieldRuleSnapshot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * MIP v1 实例校验器（MIP 协议 11.1/11.2/11.3）
 * <p>
 * 校验时机：实例写入时（新增/编辑/AI 入库/导入）。只做结构、类型与安全校验，
 * 不校验业务语义（分类存在性、模板停用由既有服务层负责）。
 * E-SYNC 冗余不一致以组件值为权威自动回写，不作为阻断错误（由调用方处理回写）。
 * <p>
 * 实例 attributes 元素结构：{element, name, value, sensitivity}
 */
public final class MipValidator {

    /** Profile 侧必填三要素（模板配置强制 1/2/3） */
    private static final Set<Integer> REQUIRED = Set.of(1, 2, 3);
    /** iconpark 官方图标名形态（与 jeecg-module-ai ItemTools.ICON_KEY_PATTERN 保持一致；模块隔离自建），
     * 如 camera / electron_dev——AI 建档（含 mock 模拟建档）icon 提名原样落库，App 端按图标名渲染、识别失败回退本地占位 */
    private static final java.util.regex.Pattern ICON_KEY_PATTERN = java.util.regex.Pattern.compile("^[a-z0-9][a-z0-9_-]{1,47}$");

    private MipValidator() {
    }

    /**
     * 校验 MIP 实例 attributes；返回错误码列表，空列表=通过
     *
     * @param attributes 实例属性数组 [{element,name,value,sensitivity}]
     * @param identity   实例身份段 {localId,name,category,icon,level}
     */
    public static List<String> validate(JSONArray attributes, JSONObject identity) {
        List<String> errs = new ArrayList<>();
        if (attributes == null || attributes.isEmpty()) {
            // attributes 为空不校验（非必填项）：AI mock 模拟建档/空载荷放行，不作为阻断错误
            return errs;
        }
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < attributes.size(); i++) {
            JSONObject a = attributes.getJSONObject(i);
            Integer elBoxed = MipAttributesCodec.elementOf(a);
            if (elBoxed == null) {
                errs.add("E-ELEM|element 非法");
                continue;
            }
            int el = elBoxed;
            Object value = a.get("value");
            if (!seen.add(el)) {
                errs.add("E-DUP|element " + el + " 重复");
                continue;
            }
            if (!MipComponentRegistry.isKnown(el)) {
                errs.add("E-ELEM|" + el + " 非法组件");
                continue;
            }
            validateValue(errs, el, value);        }
        // 实例级必填已放开（attributes 非必填项，组件缺失不阻断；名称/类别语义由调用方前置把关）
        // 冗余一致性：identity 与组件 1/2/3/4 对齐（E-SYNC 以组件值为准自动回写）
        // 组件编号：1=图标 2=名称（MipComponentRegistry 3.1）
        if (identity != null) {
            if (!Objects.equals(identity.getString("name"), attrStringValue(attributes, 2))) {
                errs.add("E-SYNC|identity.name 与组件 2 不一致");
            }
            if (!Objects.equals(identity.getString("icon"), attrStringValue(attributes, 1))) {
                errs.add("E-SYNC|identity.icon 与组件 1 不一致");
            }
        }
        return errs;
    }

    /**
     * Profile 侧校验（模板保存时调用，MIP 协议 11.1 时机一）：
     * sensitivity 只能 private→restricted 提级；LOCKED_RESTRICTED 不可降级；
     * 非 PUBLIC_CAPABLE 组件不可声明 public；形态不符组件报 E-FORM。
     *
     * @return 校验失败原因；null 表示通过
     */
    public static String validateProfile(JSONArray properties, String itemForm) {
        if (properties == null) {
            return null;
        }
        Set<Integer> elements = new HashSet<>();
        for (int i = 0; i < properties.size(); i++) {
            JSONObject p = properties.getJSONObject(i);
            Integer elBoxed = MipAttributesCodec.elementOf(p);
            if (elBoxed == null) {
                return "element 非法组件";
            }
            int el = elBoxed;
            elements.add(el);
            if (!MipComponentRegistry.isKnown(el)) {
                return "element " + el + " 非法组件";
            }
            if (!MipComponentRegistry.formAllowed(itemForm, el)) {
                return "E-FORM|element " + el + " 与形态 " + itemForm + " 不符";
            }
            String s = p.getString("sensitivity");
            if (MipComponentRegistry.LOCKED_RESTRICTED.contains(el) && !MipComponentRegistry.SENS_RESTRICTED.equals(s)) {
                return "element " + el + " 必须为 restricted，不可降级";
            }
            if (MipComponentRegistry.SENS_PUBLIC.equals(s) && !MipComponentRegistry.PUBLIC_CAPABLE.contains(el)) {
                return "element " + el + " 不可声明为 public";
            }
        }
        for (int r : REQUIRED) {
            if (!elements.contains(r)) {
                return "字段配置必须包含：图标(1)、名称(2)、类别(3)";
            }
        }
        return null;
    }

    // ================================ 私有方法 ================================

    /**
     * 组件值校验（槽位驱动，规则经 FieldRuleSnapshot 读表）：
     * 单槽位组件直接校验槽位值；多槽位组件 value 为 {槽位名:值} 对象逐槽位校验，
     * 标量容错按首槽位处理（与写路径 contentFor 一致）。
     */
    private static void validateValue(List<String> errs, int el, Object value) {
        // 为空不校验（组件值非必填项）：null/空串/空数组/空对象一律放行，仅对非空值做类型与格式约束
        if (value == null
                || (value instanceof JSONArray arr && arr.isEmpty())
                || (value instanceof JSONObject obj && obj.isEmpty())
                || (!(value instanceof JSONArray) && String.valueOf(value).trim().isEmpty())) {
            return;
        }
        Map<String, FieldRuleSnapshot.SlotRule> slots = FieldRuleSnapshot.slots(el);
        if (slots.isEmpty()) {
            return; // 未配置规则的组件不校验
        }
        if (slots.size() == 1) {
            validateSlotValue(errs, el, slots.values().iterator().next(), value);
            return;
        }
        if (value instanceof JSONObject obj) {
            for (String key : obj.keySet()) {
                FieldRuleSnapshot.SlotRule s = slots.get(key);
                if (s != null) {
                    validateSlotValue(errs, el, s, obj.get(key));
                }
            }
            return;
        }
        // 标量容错：按首槽位校验（写路径 contentFor 标量 → 首槽位）
        validateSlotValue(errs, el, slots.values().iterator().next(), value);
    }

    /** 单槽位值校验：约束读规则（maxLength/min/max/maxCount/item），未配置约束沿用旧兜底口径 */
    private static void validateSlotValue(List<String> errs, int el, FieldRuleSnapshot.SlotRule s, Object value) {
        // 为空不校验（组件值非必填项）
        if (value == null
                || (value instanceof JSONArray arr && arr.isEmpty())
                || (value instanceof JSONObject obj && obj.isEmpty())
                || (!(value instanceof JSONArray) && String.valueOf(value).trim().isEmpty())) {
            return;
        }
        String v = String.valueOf(value).trim();
        switch (s.type() == null ? "" : s.type()) {
            case "string" -> {
                int max = s.maxLength() != null ? s.maxLength() : 2000;
                if (v.length() > max) {
                    errs.add("E-LEN|" + el);
                }
            }
            case "url" -> {
                // iconpark 官方图标名形态放行（AI mock 模拟建档 icon 提名，非 URL）
                if (!(v.startsWith("https://") || v.startsWith("http://"))
                        && !ICON_KEY_PATTERN.matcher(v).matches()) {
                    errs.add("E-URL|" + el);
                }
            }
            case "int" -> {
                int i = toInt(value);
                if ((s.min() != null && i < s.min().intValue())
                        || (s.max() != null && i > s.max().intValue())) {
                    errs.add("E-RANGE|" + el);
                }
            }
            case "number" -> {
                double d = toDouble(value);
                if ((s.min() != null && d < s.min().doubleValue())
                        || (s.max() != null && d > s.max().doubleValue())) {
                    errs.add("E-RANGE|" + el);
                }
            }
            case "date" -> {
                if (v.length() > 32) {
                    errs.add("E-RANGE|" + el);
                }
            }
            case "daterange" -> {
                JSONArray r = toJSONArray(value);
                if (r == null || r.size() != 2
                        || String.valueOf(r.get(0)).compareTo(String.valueOf(r.get(1))) > 0) {
                    errs.add("E-RANGE|" + el);
                }
            }
            case "array" -> {
                JSONArray arr = toJSONArray(value);
                if (arr == null) {
                    errs.add("E-EMPTY|" + el);
                    break;
                }
                if (s.maxCount() != null && arr.size() > s.maxCount()) {
                    errs.add("E-COUNT|" + el);
                }
                if (s.isMediaItem()) {
                    for (Object u : arr) {
                        String url = u instanceof JSONObject o
                                ? (o.getString("url") != null ? o.getString("url") : o.getString("path"))
                                : String.valueOf(u);
                        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) {
                            errs.add("E-URL|" + el);
                        }
                    }
                }
            }
            case "object" -> {
                if (!(value instanceof JSONObject)) {
                    errs.add("E-EMPTY|" + el);
                }
            }
            default -> {
                // 其余类型不做额外约束
            }
        }
    }

    private static String attrStringValue(JSONArray attributes, int element) {
        for (int i = 0; i < attributes.size(); i++) {
            JSONObject a = attributes.getJSONObject(i);
            Integer el = MipAttributesCodec.elementOf(a);
            if (el != null && el == element) {
                return a.getString("value");
            }
        }
        return null;
    }

    private static JSONArray toJSONArray(Object value) {
        if (value instanceof JSONArray arr) {
            return arr;
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return JSONArray.parseArray(s);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private static int toInt(Object value) {
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return -1;
        }
    }

    private static double toDouble(Object value) {
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (Exception e) {
            return -1;
        }
    }
}
