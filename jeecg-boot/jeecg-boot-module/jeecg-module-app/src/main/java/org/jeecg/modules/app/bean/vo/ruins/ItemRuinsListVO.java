package org.jeecg.modules.app.bean.vo.ruins;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;
import org.jeecg.modules.app.bean.vo.fields.ElementTagVO;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;
import java.util.List;

@Data
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
@Schema(description = "殷墟列表对象")
public class ItemRuinsListVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "初始ID")
    private String localId;

    @Schema(description = "殷墟记录主键ID（拾取入参 ruinsId）")
    private String ruinsId;

    @Schema(description = "物品ID")
    private String itemId;

    @Schema(description = "用户ID")
    private String userId;

    @Schema(description = "分类ID")
    private String category;

    @Schema(description = "图标")
    private String icon;

    @Schema(description = "物品名称")
    private String name;

    @Schema(description = "数量")
    private Integer quantity;

    @Schema(description = "等级")
    private Integer level;

    @Schema(description = "价格")
    private Double price;

    @Schema(description = "物品描述")
    private String description;

    @Schema(description = "标签组")
    private List<ElementTagVO> tags;

    @Schema(description = "状态")
    private Integer status;

    @Schema(description = "删除时间（回收站用）")
    private Date createTime;

    @Schema(description = "与查询点距离（米，仅附近检索返回；推荐列表为 null）")
    private Long distanceM;

    @Schema(description = "丢入定位纬度（null=无定位）")
    private java.math.BigDecimal latitude;

    @Schema(description = "丢入定位经度")
    private java.math.BigDecimal longitude;

}
