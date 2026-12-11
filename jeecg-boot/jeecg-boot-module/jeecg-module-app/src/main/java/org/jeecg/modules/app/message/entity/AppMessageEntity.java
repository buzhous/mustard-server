package org.jeecg.modules.app.message.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * App 消息中心消息（tbl_app_message）
 * 落库即展示（推送失败不影响消息中心），biz_type + biz_id + user_id 幂等
 */
@Data
@TableName("tbl_app_message")
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
@Schema(name = "App消息中心消息", description = "App消息中心消息")
public class AppMessageEntity implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.ASSIGN_ID)
    @Schema(description = "ID")
    private String id;

    @Schema(description = "接收人用户Id")
    private String userId;

    @Schema(description = "消息类型：system-系统，gift-赠送（可扩展）")
    private String msgType;

    @Schema(description = "消息标题")
    private String title;

    @Schema(description = "消息摘要内容")
    private String content;

    @Schema(description = "业务事件：gift_create/gift_respond/gift_receive/gift_cancel/gift_claim_return/system_notice")
    private String bizType;

    @Schema(description = "业务主键（giftId/系统消息批次号），幂等键：biz_type+biz_id+user_id")
    private String bizId;

    @Schema(description = "点击跳转路由（如 giftDetail:xxx；空-进消息中心）")
    private String jumpRoute;

    @Schema(description = "已读状态：0-未读，1-已读")
    private Integer readFlag;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "已读时间")
    private Date readTime;

    @Schema(description = "是否推送：0-否，1-是")
    private Integer pushFlag;

    @Schema(description = "推送结果：JPush msg_id / 失败原因")
    private String pushStatus;

    @Schema(description = "删除标记：0-正常，1-已删")
    private Integer delFlag;

    @Schema(description = "创建来源（gift/system）")
    private String createBy;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "创建时间")
    private Date createTime;
}
