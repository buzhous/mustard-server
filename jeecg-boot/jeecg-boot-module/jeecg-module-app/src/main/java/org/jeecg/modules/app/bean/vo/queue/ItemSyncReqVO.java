package org.jeecg.modules.app.bean.vo.queue;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;
import org.jeecg.modules.app.bean.vo.fields.ElementAttributeVO;
import org.jeecg.modules.app.bean.vo.fields.ElementTagVO;
import org.jeecg.modules.app.bean.vo.fields.ExtendDataVO;
import org.jeecg.modules.app.bean.vo.fields.FieldElementVO;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 队列同步上传
 */
@Data
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
@Schema(description = "队列同步上传请求对象")
public class ItemSyncReqVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "物品初始Id（localId，非唯一；仅 add 首传与服务端 makeSyncId 建立关联使用，后续操作一律以 itemId 定位，可不传）", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    @JsonAlias("oriId") // 兼容旧 App 队列 payload_json 中的 'oriId' 键
    private String localId;

    @Schema(description = "物品ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private String itemId;

    @Schema(description = "库存ID")
    private String inventoryId;

    @Schema(description = "用户ID")
    private String userId;

    @Schema(description = "分类ID")
    private String categoryId;

    @Schema(description = "图标")
    private String icon;

    @Schema(description = "物品名称", requiredMode = Schema.RequiredMode.REQUIRED)
    private String name;

    @Schema(description = "数量")
    private Integer quantity;

    @Schema(description = "等级", type = "integer", minimum = "1", maximum = "4")
    private Integer level;

    @Schema(description = "价格")
    private Double price;

    @Schema(description = "物品描述")
    private String description;

    @Schema(description = "标签组")
    private List<ElementTagVO> tags;

    @Schema(description = "属性列表")
    private List<ElementAttributeVO> attributes;

    @Schema(description = "组件列表")
    private List<FieldElementVO> fields;

    @Schema(description = "状态", type = "integer", minimum = "0", maximum = "9")
    private Integer status;

    @Schema(description = "仓位ID（客户端显式指定时透传，未传走默认落仓策略）")
    private String stationId;

    @Schema(description = "仓位类型：1虚拟仓 2真实站点仓")
    private Integer stationType;

    @Schema(description = "扩展VO")
    private ExtendDataVO extendData;

    @Schema(description = "版本")
    private Integer version;

    @Schema(description = "同步状态", type = "integer", minimum = "0", maximum = "2")
    private Integer syncStatus;

    @Schema(description = "同步操作：新增-add,更新-update,销毁-destroy")
    private String syncOps;

    @Schema(description = "销毁丢入定位纬度（可选，仅 destroy 落殷墟时写入殷墟记录；未传不参与附近检索）")
    private java.math.BigDecimal latitude;

    @Schema(description = "销毁丢入定位经度（可选，仅 destroy 落殷墟时写入殷墟记录）")
    private java.math.BigDecimal longitude;

}
