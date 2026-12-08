package org.jeecg.modules.app.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftListVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftReceiveVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftReqVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftRspVO;
import org.jeecg.modules.app.bean.vo.gift.ReceiveGiftReqVO;
import org.jeecg.modules.app.entity.ItemGift;

import java.util.List;
import java.util.Map;

/**
 * 物品赠送服务接口
 */
public interface IItemGiftService extends IService<ItemGift> {

    /**
     * 创建赠送记录
     *
     * @param reqVO    赠送请求
     * @param userId   赠送者用户ID
     * @return 赠送响应
     */
    ItemGiftRspVO createGift(ItemGiftReqVO reqVO, String userId);

    /**
     * 创建赠送记录（指定账本 operator：开放平台 Agent 赠送传 LineageService.operatorAgent(appKey)）
     *
     * @param reqVO    赠送请求
     * @param userId   赠送者用户ID
     * @param operator 账本操作者标识（user / agent:xxxx）
     * @return 赠送响应
     */
    ItemGiftRspVO createGift(ItemGiftReqVO reqVO, String userId, String operator);

    /**
     * 领取赠送物品
     *
     * @param reqVO   领取请求
     * @param userId  领取者用户ID
     * @return shipRecordId/shipDepositNo：自建仓实物领取后自动创建的发运单（其余场景为 null）
     */
    Map<String, Object> receiveGift(ReceiveGiftReqVO reqVO, String userId);

    /**
     * 撤回赠送
     *
     * @param giftId 赠送记录ID
     * @param userId 操作人用户ID
     * @return 是否撤回成功
     */
    boolean cancelGift(String giftId, String userId);

    /**
     * 已领撤回：撤回赠送单全部已领取数量（新口径 2026-12-08）。
     * 接收方实例逐批扣减（0 → 销毁态），赠出方优先合并回原实例，
     * 原实例已不在（丢弃/彻底删除）则按新增处理（复制原档案新建独立实例）；
     * 普通接收（含转赠回流）一律不合并（物品赠出后可能被修改）。
     *
     * @param giftId 赠送记录ID
     * @param userId 操作人用户ID（须为赠出方本人）
     * @return revokeTotal 撤回总量 / mergedItemId 赠出方合并或新增目标实例
     */
    Map<String, Object> revokeReceived(String giftId, String userId);

    /**
     * 查询用户赠送记录列表
     *
     * @param page   分页参数
     * @param userId 用户ID
     * @param type   类型：1-我赠送的，2-我收到的
     * @return 分页结果
     */
    Page<ItemGiftListVO> queryGiftList(Page<ItemGift> page, String userId, Integer type);

    /**
     * 查询用户赠送记录列表（按状态过滤，收件箱用：type=2 且 status=0 仅查待领取定向赠送）
     */
    Page<ItemGiftListVO> queryGiftList(Page<ItemGift> page, String userId, Integer type, Integer status);

    /**
     * 查询用户赠送记录列表（状态 + 退回子状态过滤）：
     * 待领取聚合 type=2&status=0；退回待收回聚合 type=1&returnStatus=1（配合 status=4/6/7 区分退回原因）
     */
    Page<ItemGiftListVO> queryGiftList(Page<ItemGift> page, String userId, Integer type, Integer status,
                                       Integer returnStatus);

    /**
     * 查询赠送领取明细（多人领取记录）
     *
     * @param giftId 赠送记录ID
     * @return 领取明细列表（昵称、头像、数量、领取时间）
     */
    List<ItemGiftReceiveVO> queryGiftReceivers(String giftId);

    /**
     * 查询赠送详情（物品 + 双方昵称头像 + 领取记录 + 实物发运单）
     *
     * @param giftId       赠送记录ID
     * @param currentUserId 当前用户ID（仅寄件人/受赠人可见，否则抛 GIFT_NOT_EXIST）
     * @return 赠送详情VO
     */
    ItemGiftListVO queryGiftDetail(String giftId, String currentUserId);

    /**
     * 根据兑换码查询赠送记录
     *
     * @param giftCode 兑换码
     * @return 赠送记录
     */
    ItemGift getGiftByCode(String giftCode);

    /**
     * 响应定向赠送（免确认改造：仅保留拒绝）：仅指定赠送（giftType=1）且待领取（status=0）可拒，
     * 整单退回托管（置 6 + returnStatus=1，托管剩余物进赠送人收件箱待收回）；
     * accept 已随确认制下线，传 accept 返回明确业务错误（领取直接走 receive 接口）
     *
     * @param giftId 赠送记录ID
     * @param action 仅支持 reject-拒绝
     * @param userId 接收方用户ID
     * @return 处理结果（giftId/status/returnStatus）
     */
    Map<String, Object> respondGift(String giftId, String action, String userId);

    /**
     * 批量响应定向赠送（仅拒绝）：逐条独立事务处理，返回逐条结果（上限20）
     *
     * @param giftIds 赠送记录ID列表
     * @param action  仅支持 reject-拒绝
     * @param userId  接收方用户ID
     * @return 逐条结果明细：giftId/success/status/message
     */
    List<Map<String, Object>> batchRespond(List<String> giftIds, String action, String userId);

    /**
     * 赠送单惰性过期翻转：待领取（0）/部分领取（1）且 validEndTime 已过 → 置 4 已过期，
     * 剩余托管物标记 returnStatus=1（退回赠送人收件箱待收回，物品保持托管直至 claim-return 收回）
     *
     * @param gift 赠送记录（可传查询前副本）
     * @return true=本次发生了过期翻转
     */
    boolean expireIfNeeded(ItemGift gift);

    /**
     * 过期定时兜底：扫描 status IN (0,1) 且 validEndTime 已过期的赠送单，
     * 逐条条件更新翻转 4 + returnStatus=1（与领取懒校验双保险）
     *
     * @return 本次翻转单数
     */
    int expireOverdueGifts();

    /**
     * 赠送失败标记（领取校验失败，独立事务提交）：指定赠送单待领取（0）→ 置 7 赠送失败 + returnStatus=1
     * （整单托管退回赠送人收件箱，与领取同一调用链内先行落库，不受外层事务回滚影响）
     *
     * @param giftId 赠送记录ID
     */
    void markGiftFailed(String giftId);

    /**
     * 收回退回物（统一退回通道）：仅赠送人本人、returnStatus=1 时可调；
     * 托管剩余物转回赠送人资产（复用退回入库逻辑），置 returnStatus=2；
     * 幂等：returnStatus=2 时重复调用直接返回成功，不重复入库
     *
     * @param giftId 赠送记录ID
     * @param userId 操作人用户ID（须为赠送人本人）
     * @return 入库物品信息（itemId/quantity/itemInfo，与 receive 响应结构对齐：shipRecordId/shipDepositNo 恒为 null）
     */
    Map<String, Object> claimReturn(String giftId, String userId);

    /**
     * 物品级托管锁定判定：存在托管中（待领取 status=0）指定赠送单的物品不可赠送/删除/编辑/再次要约
     */
    boolean hasDirectGiftLock(String itemId);

    /**
     * 统计待领取赠送数（收件箱角标：指定好友赠送创建即待领取）
     */
    long countPendingReceive(String receiverUserId);

    /**
     * 接收码查询：返回接收人公开信息（昵称/头像/介绍）+ 接收开关状态
     */
    Map<String, Object> queryReceiverProfile(String receiverUserId);

}