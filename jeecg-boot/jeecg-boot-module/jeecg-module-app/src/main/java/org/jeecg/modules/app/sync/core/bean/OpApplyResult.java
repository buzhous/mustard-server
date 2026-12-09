package org.jeecg.modules.app.sync.core.bean;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 单条 op 应用结果（规格 2.5 结果码表）
 */
@Data
public class OpApplyResult implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String APPLIED = "applied";
    public static final String STALE = "stale";
    public static final String LOCKED = "locked";
    public static final String REJECTED = "rejected";
    /** 系统异常（事务已回滚），客户端保留 op 重试 */
    public static final String ERROR = "error";

    private String opId;
    private String result;
    /** 应用后（或拒绝时当前）state 版本 HLC，供客户端刷新夹逼基准 */
    private SyncOpDto.HlcDto stateHlc;
    private String reason;

    public static OpApplyResult of(String opId, String result, SyncOpDto.HlcDto stateHlc, String reason) {
        OpApplyResult r = new OpApplyResult();
        r.setOpId(opId);
        r.setResult(result);
        r.setStateHlc(stateHlc);
        r.setReason(reason);
        return r;
    }
}
