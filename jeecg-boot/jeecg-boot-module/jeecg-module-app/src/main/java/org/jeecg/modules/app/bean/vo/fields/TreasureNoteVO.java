package org.jeecg.modules.app.bean.vo.fields;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 藏宝图附录记录VO（extend_data.notes 数组元素，由用户端经物品同步链路写入）
 * <p>type = normal 普通附录 / dig 挖宝打卡记录；nickname 为写入端自带脱敏署名；
 * 服务端只做存取保真，不做任何业务校验。
 */
@Data
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
@Schema(description = "藏宝图附录记录VO")
public class TreasureNoteVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "写入人用户ID")
    private String userId;

    @Schema(description = "写入人昵称（写入端自带脱敏署名）")
    private String nickname;

    @Schema(description = "附录内容（挖宝记录可为打卡留言，允许为空）")
    private String content;

    @Schema(description = "写入时间（毫秒时间戳）")
    private Long time;

    @Schema(description = "记录类型：normal 普通附录 / dig 挖宝打卡")
    private String type;

    @Schema(description = "附录图片（最多 3 张，App 端保证数量，服务端仅整体 1MB 兜底）")
    private List<String> images;
}
