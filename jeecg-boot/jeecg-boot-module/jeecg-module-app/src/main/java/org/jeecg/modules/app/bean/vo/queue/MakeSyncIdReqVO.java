package org.jeecg.modules.app.bean.vo.queue;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

@Data
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
@Schema(description = "生成物品同步ID请求")
public class MakeSyncIdReqVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "物品初始Id（localId，非唯一）", requiredMode = Schema.RequiredMode.REQUIRED)
    @JsonAlias("oriId") // 兼容旧客户端仍传 'oriId' 键
    private String localId;

    @Schema(description = "物品Id")
    private String itemId;

    @Schema(description = "持有Id")
    private String inventoryId;

    @Schema(description = "队列Id")
    private String queueId;

    @Schema(description = "版本")
    private Integer version;

    @Schema(description = "同步状态")
    private Integer syncStatus;

    @Schema(description = "用户ID")
    private String userId;

}
