package org.jeecg.modules.app.bean.enums;

/**
 * content_rule 媒体元素类型词表（2 种）：mediaTypes 数组的合法取值。
 */
public enum FieldMediaType {

    IMAGE("image"),
    VIDEO("video"),
    ;

    private final String code;

    FieldMediaType(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static FieldMediaType of(String code) {
        for (FieldMediaType t : values()) {
            if (t.code.equals(code)) {
                return t;
            }
        }
        return null;
    }
}
