package org.jeecg.modules.app.bean.enums;

/**
 * content_rule 数组槽位的 item 词表（3 种）：元素内容形态。
 */
public enum FieldSlotItemType {

    /** 字符串元素（如标签组） */
    STRING("string"),
    /** 媒体元素（图片/视频，mediaTypes 仅在此形态下允许） */
    MEDIA("media"),
    /** 键值属性元素（如属性组 k/v） */
    ATTRIBUTE("attribute"),
    ;

    private final String code;

    FieldSlotItemType(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static FieldSlotItemType of(String code) {
        for (FieldSlotItemType t : values()) {
            if (t.code.equals(code)) {
                return t;
            }
        }
        return null;
    }
}
