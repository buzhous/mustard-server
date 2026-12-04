package org.jeecg.modules.admin.constant;

/**
 * 殷墟管理常量（与 app 模块 RuinsStatusEnum 保持一致）
 */
public class RuinsAdminConstant {

    /** 状态：0待拾取 */
    public static final int STATUS_NOT_PICKUP = 0;
    /** 状态：1已拾取 */
    public static final int STATUS_PICKED = 1;
    /** 状态：2收回 */
    public static final int STATUS_RECALLED = 2;
    /** 状态：3充公 */
    public static final int STATUS_CONFISCATED = 3;
    /** 状态：4已下架（App 广场不展示、不可拾取） */
    public static final int STATUS_OFF_SHELF = 4;

    /** 审核状态：0待审核 */
    public static final int AUDIT_NOT_AUDITED = 0;
    /** 审核状态：1自动过审 */
    public static final int AUDIT_AUTO_PASS = 1;
    /** 审核状态：2待人工审核（命中敏感词） */
    public static final int AUDIT_MANUAL_PENDING = 2;
    /** 审核状态：3人工过审 */
    public static final int AUDIT_MANUAL_PASS = 3;
    /** 审核状态：4审核拒绝 */
    public static final int AUDIT_REJECTED = 4;

    public static String auditStatusLabel(Integer auditStatus) {
        if (auditStatus == null) {
            return "未知";
        }
        return switch (auditStatus) {
            case AUDIT_NOT_AUDITED -> "待审核";
            case AUDIT_AUTO_PASS -> "自动过审";
            case AUDIT_MANUAL_PENDING -> "待人工审核";
            case AUDIT_MANUAL_PASS -> "人工过审";
            case AUDIT_REJECTED -> "审核拒绝";
            default -> "未知";
        };
    }

    public static String statusLabel(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case STATUS_NOT_PICKUP -> "待拾取";
            case STATUS_PICKED -> "已拾取";
            case STATUS_RECALLED -> "已收回";
            case STATUS_CONFISCATED -> "已充公";
            case STATUS_OFF_SHELF -> "已下架";
            default -> "未知";
        };
    }

    private RuinsAdminConstant() {
    }
}
