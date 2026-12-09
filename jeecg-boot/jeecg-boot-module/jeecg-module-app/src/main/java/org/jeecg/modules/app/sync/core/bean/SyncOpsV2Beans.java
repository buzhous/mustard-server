package org.jeecg.modules.app.sync.core.bean;

import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * POST /app/sync/v2/ops 请求/响应（批量 ≤50，逐条独立事务）
 */
public class SyncOpsV2Beans {

    @Data
    public static class OpsReq implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private List<SyncOpDto> ops = new ArrayList<>();
    }

    @Data
    @Accessors(chain = true)
    public static class OpsRsp implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private List<OpApplyResult> results = new ArrayList<>();
        /** 服务端时间（毫秒），客户端刷新夹逼基准 lastServerTime */
        private Long serverTime;
    }
}
