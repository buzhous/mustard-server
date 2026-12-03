package org.jeecg.modules.app.bean.enums;

import java.util.Set;

/**
 * content_rule 槽位名词表：键 = 物品 content 顶层槽位名（MIP 协议词表）。
 * <p>
 * 组件 contentRule.slots 的键必须取自本词表，服务端枚举校验，fail-fast、无端内置兜底。
 */
public final class FieldSlotKeys {

    public static final String TEXT = "text";
    public static final String MEDIAS = "medias";
    public static final String URL = "url";
    public static final String NAME = "name";
    public static final String VALUE = "value";
    public static final String ID = "id";
    public static final String DATE = "date";
    public static final String PRICE = "price";
    public static final String TAGS = "tags";
    public static final String ATTRIBUTES = "attributes";
    public static final String ATTACHMENTS = "attachments";
    public static final String TYPE = "type";
    public static final String LATITUDE = "latitude";
    public static final String LONGITUDE = "longitude";
    public static final String ADDRESS = "address";
    public static final String BRAND = "brand";
    public static final String MODEL = "model";
    /** 日期范围槽位（组件 22 有效期范围 [start,end]） */
    public static final String DATERANGE = "daterange";

    public static final Set<String> ALL = Set.of(
            TEXT, MEDIAS, URL, NAME, VALUE, ID, DATE, PRICE, TAGS,
            ATTRIBUTES, ATTACHMENTS, TYPE, LATITUDE, LONGITUDE, ADDRESS, BRAND, MODEL,
            DATERANGE);

    private FieldSlotKeys() {
    }
}
