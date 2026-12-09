package org.jeecg.modules.app.sync.core.bean;

import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * GET /app/sync/v2/changes 响应：state 增量（规格 2.5）
 * <p>
 * items[] 存活行完整快照；tombstones[] status&gt;0 行（回收站 30 天内 / 销毁终态）；
 * 双游标 (cursorTime, cursorId) 沿用；节流空响应必须回带请求原游标（客户端不推进水位）
 */
@Data
@Accessors(chain = true)
public class SyncChangesVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private List<ItemRow> items = new ArrayList<>();
    private List<TombstoneRow> tombstones = new ArrayList<>();

    /** 下一页游标（毫秒时间戳）；翻完=最后一行游标 */
    private Long cursorTime;
    private String cursorId;
    private boolean hasMore;
    /** 服务端时间（毫秒），客户端刷新 lastServerTime / 水位推进基准 */
    private Long serverTime;
    /** 存活物品总数（一次性自愈告警钩子） */
    private Long total;

    @Data
    public static class ItemRow implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private String itemId;
        private SyncOpDto.HlcDto versionHlc;
        /** 整物品快照 JSON（结构同 v1 下载行，station 由服务端补齐） */
        private String payload;
        private String stationId;
        private Integer stationType;
    }

    @Data
    public static class TombstoneRow implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private String itemId;
        /** 1 回收站墓碑 / 2 销毁终态 */
        private Integer status;
        /** 更新时间（毫秒） */
        private Long updatedAt;
    }
}
