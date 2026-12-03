package org.jeecg.modules.app.mip;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * MIP v1 组件注册表（组件定稿 27 个：1~22、27、29、30、32、33）
 * <p>
 * 语义来源：与 tbl_field_element 种子规则一致（规则入表，DB 唯一数据源）；
 * 槽位内容契约（原 valueType）经 {@link org.jeecg.modules.app.utils.FieldRuleSnapshot} 读表获取。
 * <p>
 * sensitivity 规则（MIP 协议 3.1 注①②③ / 10.3 缺陷③）：
 * - 默认值来自本注册表，Profile 只能 private → restricted 单向提级；
 * - {@link #LOCKED_RESTRICTED} 中组件任何 Profile 均不得降级为 public；
 * - Profile 含 element 21（证件类）时，该 Profile 内 element 12 自动提级 restricted。
 */
public final class MipComponentRegistry {

    /** 组件形态：通用 / 虚拟物品专用 / 实物物品专用 */
    public static final String FORM_GENERAL = "general";
    public static final String FORM_VIRTUAL = "virtual";
    public static final String FORM_PHYSICAL = "physical";

    /** sensitivity 三级 */
    public static final String SENS_PUBLIC = "public";
    public static final String SENS_PRIVATE = "private";
    public static final String SENS_RESTRICTED = "restricted";

    /** 绝对 restricted：证件号/定位/有效期范围/购买凭证等同密码性质，任何 Profile 不得降级 */
    public static final Set<Integer> LOCKED_RESTRICTED = Set.of(17, 18, 21, 22, 33);

    /** 允许声明为 public 的展示性组件（其余组件 Profile 声明 public 一律拒绝） */
    public static final Set<Integer> PUBLIC_CAPABLE = Set.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 27, 29);

    /** 证件号组件：Profile 含 21 时 element 12 自动提级 restricted */
    public static final int ELEMENT_CERT_NO = 21;
    public static final int ELEMENT_IMAGES = 12;

    private static final Map<Integer, Component> COMPONENTS;

    static {
        Map<Integer, Component> m = new LinkedHashMap<>();
        // ===== 通用组件 1-22（对齐 MIP 协议 3.1）=====
        m.put(1, new Component(1, "图标", SENS_PUBLIC, FORM_GENERAL));
        m.put(2, new Component(2, "名称", SENS_PUBLIC, FORM_GENERAL));
        m.put(3, new Component(3, "类别", SENS_PUBLIC, FORM_GENERAL));
        m.put(4, new Component(4, "等级", SENS_PUBLIC, FORM_GENERAL));
        m.put(5, new Component(5, "购入时间", SENS_PRIVATE, FORM_GENERAL));
        m.put(6, new Component(6, "价格", SENS_PRIVATE, FORM_GENERAL));
        m.put(7, new Component(7, "数量", SENS_PRIVATE, FORM_GENERAL));
        m.put(8, new Component(8, "描述", SENS_PUBLIC, FORM_GENERAL));
        m.put(9, new Component(9, "特殊描述", SENS_PRIVATE, FORM_GENERAL));
        m.put(10, new Component(10, "标签组", SENS_PUBLIC, FORM_GENERAL));
        m.put(11, new Component(11, "属性组", SENS_PRIVATE, FORM_GENERAL));
        m.put(12, new Component(12, "图片", SENS_PRIVATE, FORM_GENERAL));
        m.put(13, new Component(13, "视频", SENS_PRIVATE, FORM_GENERAL));
        m.put(14, new Component(14, "图文", SENS_PRIVATE, FORM_GENERAL));
        m.put(15, new Component(15, "附件", SENS_PRIVATE, FORM_GENERAL));
        m.put(16, new Component(16, "电子书", SENS_PRIVATE, FORM_GENERAL));
        m.put(17, new Component(17, "密码", SENS_RESTRICTED, FORM_GENERAL));
        m.put(18, new Component(18, "定位", SENS_RESTRICTED, FORM_GENERAL));
        m.put(19, new Component(19, "富文本", SENS_PRIVATE, FORM_GENERAL));
        m.put(20, new Component(20, "3D模型", SENS_PRIVATE, FORM_GENERAL));
        m.put(21, new Component(21, "证件号", SENS_RESTRICTED, FORM_GENERAL));
        m.put(22, new Component(22, "有效期范围", SENS_RESTRICTED, FORM_GENERAL));
        // ===== V 系列 · 虚拟物品（MIP 协议 3.2，收敛后仅 27）=====
        m.put(27, new Component(27, "链上凭证", SENS_PUBLIC, FORM_VIRTUAL));
        // ===== P 系列 · 实物物品（MIP 协议 3.2，收敛后仅 29/30/32/33）=====
        m.put(29, new Component(29, "品牌信息", SENS_PUBLIC, FORM_PHYSICAL));
        m.put(30, new Component(30, "序列号", SENS_PRIVATE, FORM_PHYSICAL));
        m.put(32, new Component(32, "保修信息", SENS_PRIVATE, FORM_PHYSICAL));
        m.put(33, new Component(33, "购买凭证", SENS_RESTRICTED, FORM_PHYSICAL));
        COMPONENTS = Collections.unmodifiableMap(m);
    }

    private MipComponentRegistry() {
    }

    public static Component get(int element) {
        return COMPONENTS.get(element);
    }

    public static boolean isKnown(int element) {
        return COMPONENTS.containsKey(element);
    }

    public static String defaultSensitivity(int element) {
        Component c = COMPONENTS.get(element);
        return c == null ? null : c.defaultSensitivity;
    }

    public static String form(int element) {
        Component c = COMPONENTS.get(element);
        return c == null ? null : c.form;
    }

    /**
     * Profile 的 item_form（virtual/physical/both）是否允许启用该组件
     */
    public static boolean formAllowed(String profileForm, int element) {
        String f = form(element);
        if (f == null || FORM_GENERAL.equals(f)) {
            return true;
        }
        if ("both".equals(profileForm)) {
            return true;
        }
        return f.equals(profileForm);
    }

    /** 组件定义（不可变）：槽位内容契约经 FieldRuleSnapshot 读表（valueType 已随规则入表移除） */
    public record Component(int element, String name,
                            String defaultSensitivity, String form) {
    }
}
