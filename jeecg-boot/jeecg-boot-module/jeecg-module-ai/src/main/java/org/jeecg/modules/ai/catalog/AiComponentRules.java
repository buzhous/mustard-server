package org.jeecg.modules.ai.catalog;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.parser.Feature;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.ai.port.FieldCatalogPort;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 侧组件槽位规则服务（规则入表的 AI 运行时读取点）：
 * 经 {@link FieldCatalogPort} 读 tbl_field_element.content_rule，本地短 TTL 快照，
 * 静态目录（{@link AiComponentCatalog}）只保留 name/sensitivity/form 语义，
 * 槽位内容契约（原 valueType）以此为准。
 */
@Slf4j
@Service
public class AiComponentRules {

    /** 快照 TTL：组件规则低频变更，30 秒内不重读 */
    private static final long TTL_MS = 30_000L;

    /** 单槽位规则（AI 校验与提示词组件表所需最小集） */
    public record Slot(String name, String type, String item, Integer maxCount, Integer maxLength) {
        public boolean isMediaItem() {
            return "media".equals(item);
        }

        public boolean isStringItem() {
            return "string".equals(item);
        }

        public boolean isAttributeItem() {
            return "attribute".equals(item);
        }
    }

    private final FieldCatalogPort port;
    private volatile Map<Integer, Map<String, Slot>> byElement = Map.of();
    private volatile long loadedAt = 0;

    public AiComponentRules(FieldCatalogPort port) {
        this.port = port;
    }

    /** 组件槽位规则（键=槽位名，有序；未配置规则/未知组件返回空 Map） */
    public Map<String, Slot> slots(int element) {
        ensureLoaded();
        return byElement.getOrDefault(element, Map.of());
    }

    /** 首个槽位（单槽位组件便捷读取；未配置规则返回 null） */
    public Slot firstSlot(int element) {
        Map<String, Slot> slots = slots(element);
        return slots.isEmpty() ? null : slots.values().iterator().next();
    }

    // ==================== 提示词组件表生成（slots 即输出契约） ====================

    /** fields[] 可写元素表（markdown 表格，从规则快照生成；多槽位组件标注 {槽位:值} 对象形态） */
    public String promptComponentTable() {
        StringBuilder sb = new StringBuilder();
        sb.append("| element | 组件 | value 形态 |\n|---|---|---|\n");
        for (int e = 1; e <= 33; e++) {
            if (AiComponentCatalog.TOP_LEVEL_ELEMENTS.contains(e)
                    || AiComponentCatalog.LOCKED_RESTRICTED.contains(e)) {
                continue;
            }
            AiComponentCatalog.Component def = AiComponentCatalog.get(e);
            if (def == null) {
                continue;
            }
            sb.append("| ").append(e).append(" | ").append(def.name())
                    .append(" | ").append(valueShape(e)).append(" |\n");
        }
        return sb.toString();
    }

    /**
     * 组件白名单区块（建档提示词 {{COMPONENT_TABLE}} 填充）：
     * 可写元素表 + 禁止写入 + 绝对红线；读表异常时降级静态兜底表（27 组件口径）
     */
    public String promptComponentSection() {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("fields[] 的 element 只能取以下值（单槽位组件直接传值，多槽位组件传 {槽位:值} 对象）：\n\n");
            sb.append(promptComponentTable());
            sb.append("\n**禁止写入 fields 的元素**：1 图标 / 2 名称 / 3 类别 / 7 数量 / 8 描述 / 10 标签组 / 11 属性组")
                    .append("（已由顶层槽位表达，7 数量与「件数=行数」语义冲突）；\n");
            sb.append("**绝对红线（绝不落值）**：17 密码 / 18 定位 / 21 证件号 / 22 有效期范围 / 33 购买凭证")
                    .append("——识别到相关信息时**不生成对应 field**，把「该字段请手动补录」类提示语放进 manualFill。");
            return sb.toString();
        } catch (Exception e) {
            log.warn("[aiComponentRules] 组件表生成失败，降级静态兜底表：{}", e.getMessage());
            return FALLBACK_COMPONENT_SECTION;
        }
    }

    /** 组件 value 形态描述：单槽位按槽位类型；多槽位为 {槽位:类型} 对象 */
    private String valueShape(int element) {
        Map<String, Slot> slots = slots(element);
        if (slots.isEmpty()) {
            return "标量";
        }
        if (slots.size() == 1) {
            return slotShape(slots.values().iterator().next());
        }
        StringBuilder sb = new StringBuilder("对象 {");
        boolean first = true;
        for (Slot s : slots.values()) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append('"').append(s.name()).append("\":").append(slotShape(s));
        }
        return sb.append('}').toString();
    }

    private String slotShape(Slot s) {
        String t = s.type() == null ? "" : s.type();
        return switch (t) {
            case "string" -> s.maxLength() != null ? "string≤" + s.maxLength() : "string";
            case "url" -> "url";
            case "number" -> "number（纯数字）";
            case "int" -> "int";
            case "date" -> "date（yyyy-MM-dd）";
            case "daterange" -> "[起,止]";
            case "object" -> "obj";
            case "array" -> arrayShape(s);
            default -> "文本";
        };
    }

    private String arrayShape(Slot s) {
        String suffix = s.maxCount() != null ? "≤" + s.maxCount() : "";
        if (s.isMediaItem()) {
            return "URL数组" + suffix;
        }
        if (s.isStringItem()) {
            return "字符串数组" + suffix;
        }
        return "[{name,value}]" + suffix;
    }

    /** 静态兜底组件表（读表失败降级；27 组件定稿口径，与 DB 种子一致） */
    private static final String FALLBACK_COMPONENT_SECTION = """
            fields[] 的 element 只能取以下值（单槽位组件直接传值，多槽位组件传 {槽位:值} 对象）：

            | element | 组件 | value 形态 |
            |---|---|---|
            | 4 | 等级 | int |
            | 5 | 购入时间 | date（yyyy-MM-dd） |
            | 6 | 价格 | number（纯数字） |
            | 9 | 特殊描述 | string≤128 |
            | 12 | 图片 | URL数组≤9 |
            | 13 | 视频 | URL数组≤1 |
            | 14 | 图文 | 对象 {"text":string≤500,"medias":URL数组≤3} |
            | 15 | 附件 | URL数组≤9 |
            | 16 | 电子书 | 对象 {"url":url,"name":string≤255,"type":string} |
            | 19 | 富文本 | string≤20000 |
            | 20 | 3D模型 | 对象 {"url":url,"name":string≤255,"type":string} |
            | 27 | 链上凭证 | string≤128 |
            | 29 | 品牌信息 | 对象 {"brand":string≤25,"model":string≤25} |
            | 30 | 序列号 | string≤64 |
            | 32 | 保修信息 | obj |

            **禁止写入 fields 的元素**：1 图标 / 2 名称 / 3 类别 / 7 数量 / 8 描述 / 10 标签组 / 11 属性组（已由顶层槽位表达，7 数量与「件数=行数」语义冲突）；
            **绝对红线（绝不落值）**：17 密码 / 18 定位 / 21 证件号 / 22 有效期范围 / 33 购买凭证——识别到相关信息时**不生成对应 field**，把「该字段请手动补录」类提示语放进 manualFill。""";

    // ==================== 内部 ====================

    private Integer integerOf(JSONObject s, String key) {
        Object v = s.get(key);
        return v instanceof Number n ? n.intValue() : null;
    }

    private void ensureLoaded() {
        long now = System.currentTimeMillis();
        if (now - loadedAt < TTL_MS) {
            return;
        }
        synchronized (this) {
            if (System.currentTimeMillis() - loadedAt < TTL_MS) {
                return;
            }
            try {
                Map<Integer, Map<String, Slot>> next = new LinkedHashMap<>();
                for (FieldCatalogPort.AiComponentRule r : port.listRules()) {
                    if (r.element() == null || r.contentRule() == null || r.contentRule().isBlank()) {
                        continue; // NULL = 未配置，合法
                    }
                    try {
                        JSONObject root = JSON.parseObject(r.contentRule(), Feature.OrderedField);
                        JSONObject slots = root == null ? null : root.getJSONObject("slots");
                        if (slots == null || slots.isEmpty()) {
                            continue;
                        }
                        Map<String, Slot> parsed = new LinkedHashMap<>();
                        for (String name : slots.keySet()) {
                            JSONObject s = slots.getJSONObject(name);
                            if (s != null) {
                                parsed.put(name, new Slot(name, s.getString("type"), s.getString("item"),
                                        integerOf(s, "maxCount"), integerOf(s, "maxLength")));
                            }
                        }
                        next.put(r.element(), Collections.unmodifiableMap(parsed));
                    } catch (Exception e) {
                        log.warn("[aiComponentRules] 组件 {} 规则解析失败，跳过：{}", r.element(), e.getMessage());
                    }
                }
                byElement = Collections.unmodifiableMap(next);
            } catch (Exception e) {
                log.warn("[aiComponentRules] 规则快照刷新失败（保留旧快照）：{}", e.getMessage());
            }
            loadedAt = System.currentTimeMillis();
        }
    }
}
