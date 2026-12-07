package org.jeecg.modules.app.bean.vo.item;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 藏宝图附近清单 VO（App 端「藏宝图」TAB）
 */
@Data
@Accessors(chain = true)
@Schema(description = "藏宝图附近清单VO")
public class TreasureNearbyVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "物品Id（雪花生成的字符串，防精度丢失）")
    private String itemId;

    @Schema(description = "藏宝图名称")
    private String name;

    @Schema(description = "等级 1-5")
    private Integer level;

    @Schema(description = "封面图")
    private String cover;

    @Schema(description = "藏宝状态 0未挖宝 1已挖宝")
    private Integer status;

    @Schema(description = "状态文案 未挖宝/已挖宝")
    private String statusText;

    @Schema(description = "纬度")
    private BigDecimal latitude;

    @Schema(description = "经度")
    private BigDecimal longitude;

    @Schema(description = "定位地址")
    private String address;

    @Schema(description = "描述（挖宝提示）")
    private String description;

    @Schema(description = "与查询点距离（米）")
    private Long distanceM;
}
