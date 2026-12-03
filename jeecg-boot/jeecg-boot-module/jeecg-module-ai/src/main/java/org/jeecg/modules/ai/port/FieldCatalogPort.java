package org.jeecg.modules.ai.port;

import java.util.List;

/**
 * 组件规则端口：ai 模块读取字段字典组件规则（app 模块桥接实现）
 * <p>
 * 数据源 tbl_field_element（规则入表，DB 唯一数据源）；仅启用组件。
 * contentRule 为原始 JSON 字符串（{"slots": {...}}），NULL = 未配置合法。
 */
public interface FieldCatalogPort {

    /**
     * 组件规则清单（启用组件全量，按 sort 升序）
     */
    List<AiComponentRule> listRules();

    /** 组件规则行（contentRule 原始 JSON 字符串，未配置为 null） */
    record AiComponentRule(Integer element, String name, String sensitivity,
                           Integer visible, String contentRule) {
    }
}
