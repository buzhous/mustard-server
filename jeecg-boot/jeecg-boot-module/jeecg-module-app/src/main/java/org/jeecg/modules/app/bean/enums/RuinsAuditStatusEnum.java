package org.jeecg.modules.app.bean.enums;

import java.util.List;

/**
 * 殷墟审核状态（与 admin 模块 RuinsAdminConstant 审核常量保持一致）
 */
public enum RuinsAuditStatusEnum {

    /** 0 待审核（自动审核前的初始态/异常兜底前的空档） */
    NOT_AUDITED(0, "待审核"),
    /** 1 自动过审（未命中敏感词） */
    AUTO_PASS(1, "自动过审"),
    /** 2 待人工审核（命中敏感词或自动审核异常） */
    MANUAL_PENDING(2, "待人工审核"),
    /** 3 人工过审 */
    MANUAL_PASS(3, "人工过审"),
    /** 4 审核拒绝（人工判定不通过） */
    REJECTED(4, "审核拒绝");

    private final int code;
    private final String label;

    RuinsAuditStatusEnum(int code, String label) {
        this.code = code;
        this.label = label;
    }

    public int getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    /** 放行状态码（广场可见、可拾取）：自动过审 / 人工过审 */
    public static final List<Integer> PASSED_CODES = List.of(AUTO_PASS.code, MANUAL_PASS.code);

    public static boolean isPassed(Integer status) {
        return status != null && PASSED_CODES.contains(status);
    }
}
