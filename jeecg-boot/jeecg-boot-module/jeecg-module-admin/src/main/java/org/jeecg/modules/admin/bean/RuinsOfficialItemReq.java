package org.jeecg.modules.admin.bean;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 官方物品建档/编辑请求（后台运营管理-官方物品管理）
 */
@Data
public class RuinsOfficialItemReq {

    /** 编辑时必传（新建为空） */
    private String itemId;

    /** 物品名称（必填） */
    private String name;

    /** 等级（1-5，默认 1） */
    private Integer level;

    /** 描述（选填） */
    private String description;

    /** 封面图 URL（逗号分隔多图，首图作 icon） */
    private String coverUrl;

    /** 标签（逗号分隔名称，落 tags JSON [{id,name,color,sort}]，App 广场渲染彩色标签） */
    private String tags;

    /** 价格（选填，默认 0） */
    private BigDecimal price;

    /** 丢入定位纬度（选填，与经度成对提供；丢弃殷墟后参与 App「附近」检索） */
    private BigDecimal latitude;

    /** 丢入定位经度（选填，与纬度成对提供） */
    private BigDecimal longitude;

    /** 定位地址说明（选填，App 附近卡片展示） */
    private String address;
}
