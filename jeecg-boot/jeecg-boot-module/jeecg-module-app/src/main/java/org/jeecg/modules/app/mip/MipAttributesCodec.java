package org.jeecg.modules.app.mip;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.app.bean.enums.FieldSlotKeys;
import org.jeecg.modules.app.utils.FieldRuleSnapshot;

import java.util.Map;

/**
 * MIP v1 fields 原地升级编解码器（MIP 协议 10.3 最终方案 #1/#3）
 * <p>
 * fields 组件对象结构：{element, name, sort, visible, attributes, content}（保持不变），
 * 仅追加 sensitivity 键 —— App/服务端既有 fields 引用继续工作，content 仍为值载体。
 * <p>
 * sensitivity 为<strong>服务端单点计算</strong>：注册表默认 + Profile 覆盖（仅 private→restricted）
 * + 证件类 element 12 提级规则；App 与 AI 只产值不产级（协议 10.3 缺陷③）。
 * 本类所有方法幂等：重复执行结果一致，可安全用于迁移脚本与写入链路。
 */
public final class MipAttributesCodec {

    private MipAttributesCodec() {
    }

    /**
     * 容错提取 element 编号：缺失/非数字（存量脏数据如字符串）返回 null 而非抛异常，
     * 保证迁移与视图装配不因单条脏组件中断。
     */
    public static Integer elementOf(JSONObject o) {
        if (o == null) {
            return null;
        }
        Object v = o.get("element");
        if (v == null) {
            return null;
        }
        if (v instanceof Number num) {
            return num.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 单点计算组件 sensitivity：
     * 1) 注册表默认值；2) Profile 声明覆盖（仅 private→restricted 方向，LOCKED 组件强制 restricted）；
     * 3) Profile 含 element 21 时 element 12 自动提级 restricted。
     *
     * @param element     组件编号
     * @param profileProperties Profile 的 properties 数组，可为 null（无 Profile 时用注册表默认）
     */
    public static String resolveSensitivity(int element, JSONArray profileProperties) {
        String resolved = MipComponentRegistry.defaultSensitivity(element);
        if (profileProperties != null) {
            for (int i = 0; i < profileProperties.size(); i++) {
                JSONObject p = profileProperties.getJSONObject(i);
                Integer pe = elementOf(p);
                if (pe == null || pe != element) {
                    continue;
                }
                String declared = p.getString("sensitivity");
                if (MipComponentRegistry.SENS_RESTRICTED.equals(declared)
                        && !MipComponentRegistry.SENS_PUBLIC.equals(resolved)) {
                    resolved = MipComponentRegistry.SENS_RESTRICTED;
                }
                break;
            }
        }
        // 证件类 Profile：element 12（图片）与证件号同级保护
        if (element == MipComponentRegistry.ELEMENT_IMAGES
                && containsElement(profileProperties, MipComponentRegistry.ELEMENT_CERT_NO)) {
            resolved = MipComponentRegistry.SENS_RESTRICTED;
        }
        // LOCKED 组件兜底（Profile 非法声明已由 validateProfile 拦截，此处防御性强制）
        if (MipComponentRegistry.LOCKED_RESTRICTED.contains(element)) {
            resolved = MipComponentRegistry.SENS_RESTRICTED;
        }
        return resolved;
    }

    /**
     * fields 原地升级：为每个组件对象追加 sensitivity 键（保留 element/name/sort/visible/attributes/content 全部既有键）。
     * 幂等：已有 sensitivity 直接按当前规则重算覆盖。
     *
     * @param fieldsJson 原 fields JSON 字符串
     * @param profile    Profile 文档 JSONObject（含 properties），可为 null
     * @return 升级后的 fields JSON 字符串；入参非法时原样返回
     */
    public static String upgradeFields(String fieldsJson, JSONObject profile) {
        if (fieldsJson == null || fieldsJson.isBlank()) {
            return fieldsJson;
        }
        JSONArray fields;
        try {
            fields = JSONArray.parseArray(fieldsJson);
        } catch (Exception e) {
            return fieldsJson;
        }
        if (fields == null) {
            return fieldsJson;
        }
        JSONArray properties = profile == null ? null : profile.getJSONArray("properties");
        for (int i = 0; i < fields.size(); i++) {
            JSONObject f = fields.getJSONObject(i);
            Integer el = elementOf(f);
            if (el == null || !MipComponentRegistry.isKnown(el)) {
                continue;
            }
            f.put("sensitivity", resolveSensitivity(el, properties));
        }
        return JSON.toJSONString(fields);
    }

    /**
     * 从 content 对象提取组件值（槽位驱动，规则经 {@link FieldRuleSnapshot} 读表）：
     * 单槽位组件返回槽位值（媒体槽位保持 MIP 值形态 = url 数组）；
     * 多槽位组件返回 {槽位名: 槽位值} 对象；未配置规则的组件按旧口径 value/text 兜底。
     * 只读不改存储；提取结果用于 MIP 实例视图装配与校验。
     */
    public static Object contentValue(int element, JSONObject content) {
        if (content == null) {
            return null;
        }
        Map<String, FieldRuleSnapshot.SlotRule> slots = FieldRuleSnapshot.slots(element);
        if (slots.isEmpty()) {
            return firstNonNull(content, "value", "text");
        }
        if (slots.size() == 1) {
            return slotViewValue(content, slots.values().iterator().next());
        }
        JSONObject merged = new JSONObject(true);
        for (FieldRuleSnapshot.SlotRule s : slots.values()) {
            Object v = slotViewValue(content, s);
            if (v != null) {
                merged.put(s.name(), v);
            }
        }
        return merged.isEmpty() ? null : merged;
    }

    /** 单槽位取值：媒体槽位（medias/attachments）摊平为 url 数组，其余槽位直出 */
    private static Object slotViewValue(JSONObject content, FieldRuleSnapshot.SlotRule slot) {
        if (FieldSlotKeys.MEDIAS.equals(slot.name()) || FieldSlotKeys.ATTACHMENTS.equals(slot.name())) {
            return mediasToUrls(content.getJSONArray(slot.name()));
        }
        return content.get(slot.name());
    }

    /**
     * fields JSON → MIP 实例 attributes 数组 [{element,name,value,sensitivity}]
     * （出域视图装配用，不改动存储）
     */
    public static JSONArray buildAttributes(String fieldsJson, JSONObject profile) {
        JSONArray out = new JSONArray();
        if (fieldsJson == null || fieldsJson.isBlank()) {
            return out;
        }
        JSONArray fields;
        try {
            fields = JSONArray.parseArray(fieldsJson);
        } catch (Exception e) {
            return out;
        }
        if (fields == null) {
            return out;
        }
        JSONArray properties = profile == null ? null : profile.getJSONArray("properties");
        for (int i = 0; i < fields.size(); i++) {
            JSONObject f = fields.getJSONObject(i);
            Integer el = elementOf(f);
            if (el == null || !MipComponentRegistry.isKnown(el)) {
                continue;
            }
            JSONObject a = new JSONObject();
            a.put("element", el);
            a.put("name", f.getString("name"));
            a.put("value", contentValue(el, f.getJSONObject("content")));
            a.put("sensitivity", f.getString("sensitivity") != null
                    ? f.getString("sensitivity")
                    : resolveSensitivity(el, properties));
            out.add(a);
        }
        return out;
    }

    // ================================ 私有方法 ================================

    private static boolean containsElement(JSONArray properties, int element) {
        if (properties == null) {
            return false;
        }
        for (int i = 0; i < properties.size(); i++) {
            JSONObject p = properties.getJSONObject(i);
            Integer pe = elementOf(p);
            if (pe != null && pe == element) {
                return true;
            }
        }
        return false;
    }

    private static Object firstNonNull(JSONObject content, String... keys) {
        for (String k : keys) {
            Object v = content.get(k);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    /** 媒体槽位数组 [{url|path,...}] → url 数组（MIP 值形态） */
    private static JSONArray mediasToUrls(JSONArray medias) {
        if (medias == null || medias.isEmpty()) {
            return null;
        }
        JSONArray urls = new JSONArray();
        for (int i = 0; i < medias.size(); i++) {
            JSONObject m = medias.getJSONObject(i);
            if (m == null) {
                continue;
            }
            String url = m.getString("url") != null ? m.getString("url") : m.getString("path");
            if (url != null) {
                urls.add(url);
            }
        }
        return urls.isEmpty() ? null : urls;
    }
}
