package org.jeecg.modules.app.bean.enums;

import java.util.Set;

/**
 * content_rule 槽位类型词表（8 种）+ 约束键归属矩阵：
 * 每种类型只允许挂载归属矩阵内的约束键，未知键保存即拒绝（fail-fast）。
 */
public enum FieldSlotType {

    /** 文本：maxLength / minLines / placeholder */
    STRING("string", Set.of("maxLength", "minLines", "placeholder")),
    /** 链接：maxLength / placeholder */
    URL("url", Set.of("maxLength", "placeholder")),
    /** 小数：min / max / decimalScale / placeholder */
    NUMBER("number", Set.of("min", "max", "decimalScale", "placeholder")),
    /** 整数：min / max / placeholder */
    INT("int", Set.of("min", "max", "placeholder")),
    /** 日期：pastYears / futureYears */
    DATE("date", Set.of("pastYears", "futureYears")),
    /** 日期范围：pastYears / futureYears */
    DATERANGE("daterange", Set.of("pastYears", "futureYears")),
    /** 对象：无约束键（结构由消费方约定） */
    OBJECT("object", Set.of()),
    /** 数组：item（必带）/ maxCount / mediaTypes（仅 item=media） */
    ARRAY("array", Set.of("item", "maxCount", "mediaTypes")),
    ;

    private final String code;
    private final Set<String> allowedConstraints;

    FieldSlotType(String code, Set<String> allowedConstraints) {
        this.code = code;
        this.allowedConstraints = allowedConstraints;
    }

    public String getCode() {
        return code;
    }

    public Set<String> getAllowedConstraints() {
        return allowedConstraints;
    }

    public static FieldSlotType of(String code) {
        for (FieldSlotType t : values()) {
            if (t.code.equals(code)) {
                return t;
            }
        }
        return null;
    }
}
