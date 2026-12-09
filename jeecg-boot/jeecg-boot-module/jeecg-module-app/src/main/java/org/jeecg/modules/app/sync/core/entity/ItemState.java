package org.jeecg.modules.app.sync.core.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 同步 v2 当前状态表（同步权威）：整物品状态 + HLC 版本 + 生命周期
 * <p>
 * status 语义：0 存活 / 1 回收站墓碑（可复活，30 天窗口）/ 2 销毁终态（殷墟，不可复活）
 */
@Data
@TableName("tbl_item_state")
public class ItemState implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 物品全局主键（客户端 ULID 或 v1 迁移 itemId） */
    @TableId(type = IdType.INPUT)
    private String itemId;

    /** 归属用户 */
    private String uid;

    /** HLC 物理分量（毫秒） */
    private Long versionP;

    /** HLC 逻辑分量 */
    private Integer versionL;

    /** HLC 设备分量（'server' 表示服务端直写） */
    private String versionD;

    /** 0 存活 / 1 回收站墓碑 / 2 销毁终态 */
    private Integer status;

    /** 整物品状态 JSON（put 快照，对协议层不透明） */
    private String payload;

    /** 更新时间（毫秒精度，增量双游标依赖） */
    private Date updateTime;
}
