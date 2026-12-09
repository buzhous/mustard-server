package org.jeecg.modules.app.sync.core.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 同步 v2 操作日志（append-only）：审计 + 上传幂等
 * <p>
 * opId 为幂等键：重传命中已存在行时返回首次 result（规格 2.5 op 应用规则第 1 步）
 */
@Data
@TableName("tbl_item_op")
public class ItemOpLog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** opId（ULID，上传幂等键） */
    @TableId(type = IdType.INPUT)
    private String opId;

    private String itemId;

    private String uid;

    /** HLC 物理分量 */
    private Long hlcP;

    /** HLC 逻辑分量 */
    private Integer hlcL;

    /** 操作来源设备 */
    private String deviceId;

    /** put / delete / destroy */
    private String opType;

    /** destroy 部分数量 */
    private Integer quantity;

    /** applied / stale / locked / rejected / error */
    private String result;

    /** 到达时间 */
    private Date createTime;
}
