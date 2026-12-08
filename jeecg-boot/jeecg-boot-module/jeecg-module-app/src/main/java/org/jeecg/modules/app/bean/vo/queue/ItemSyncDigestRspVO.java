package org.jeecg.modules.app.bean.vo.queue;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.util.List;

/**
 * 物品摘要对账响应（两阶段轻量对账专用）：
 * 仅含 id/状态/版本等轻量字段（无 fields/icon/description 等重字段），
 * 客户端每次启动据此与本地物品集合比对，一致则零明细流量完成对账；
 * 有差异时客户端再触发全量明细拉取（forceFull 节流豁免）
 */
@Data
@Accessors(chain = true)
public class ItemSyncDigestRspVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "该用户同步记录总数")
    private Long total;

    @Schema(description = "是否还有下一页")
    private Boolean hasMore;

    @Schema(description = "下一页页码（hasMore=true 时客户端用它继续拉取）")
    private Integer nextNo;

    @Schema(description = "摘要行列表")
    private List<ItemDigestVO> list;

    /**
     * 单行摘要：itemId 为客户端本地物品的 remoteId 对账键；
     * status=3 表示该物品已删除（墓碑），客户端本地存在即应移除
     */
    @Data
    @Accessors(chain = true)
    public static class ItemDigestVO implements Serializable {

        private static final long serialVersionUID = 1L;

        @Schema(description = "同步物品ID")
        private String itemId;

        @Schema(description = "源物品ID")
        private String localId;

        @Schema(description = "物品状态（1正常 3已删除）")
        private Integer status;

        @Schema(description = "乐观锁版本")
        private Integer version;

        @Schema(description = "数量")
        private Integer quantity;

        @Schema(description = "最后更新时间（epoch ms）")
        private Long updateTime;
    }
}
