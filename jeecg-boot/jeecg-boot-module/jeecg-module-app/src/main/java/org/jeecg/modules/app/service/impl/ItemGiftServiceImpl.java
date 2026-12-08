package org.jeecg.modules.app.service.impl;

import org.jeecg.modules.app.service.StatsEventService;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.enums.GiftStatusEnum;
import org.jeecg.modules.app.bean.enums.GiftTypeEnum;
import org.jeecg.modules.app.bean.enums.ItemStatusEnum;
import org.jeecg.modules.app.bean.enums.SyncStatusEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftListVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftReceiveVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftReqVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftRspVO;
import org.jeecg.modules.app.bean.vo.gift.ReceiveGiftReqVO;
import org.jeecg.modules.app.constant.StorageInConstant;
import org.jeecg.modules.app.entity.*;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.mapper.ItemGiftMapper;
import org.jeecg.modules.app.mapper.ItemGiftReceiveMapper;
import org.jeecg.modules.app.mip.LineageService;
import org.jeecg.modules.app.mip.MipEventType;
import org.jeecg.modules.app.service.IAppUserService;
import org.jeecg.modules.app.service.IItemGiftService;
import org.jeecg.modules.app.service.IItemInfoService;
import org.jeecg.modules.app.service.IItemSyncService;
import org.jeecg.modules.app.service.IItemUserInventoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ItemGiftServiceImpl extends ServiceImpl<ItemGiftMapper, ItemGift> implements IItemGiftService {

    @Lazy
    @Autowired
    private IItemUserInventoryService itemUserInventoryService;

    @Autowired
    private StatsEventService statsEventService;

    @Lazy
    @Autowired
    private IItemInfoService itemInfoService;

    @Lazy
    @Autowired
    private IItemSyncService itemSyncService;

    @Lazy
    @Autowired
    private IAppUserService appUserService;

    @Autowired
    private ItemGiftReceiveMapper itemGiftReceiveMapper;

    @Autowired
    private org.jeecg.modules.app.mapper.ItemStorageInMapper itemStorageInMapper;

    @Lazy
    @Autowired
    private LineageService lineageService;

    /** 快递单查询：收件码（pickCode）与运单号 */
    @Autowired
    private org.jeecg.modules.app.service.Kuaidi100Service kuaidi100Service;

    /** D1 流转要约锁（App 端赠送硬约束） */
    @Lazy
    @Autowired
    private org.jeecg.modules.app.service.ItemFlowService itemFlowService;

    /** 自注入代理：批量响应逐条独立事务 */
    @Lazy
    @Autowired
    private IItemGiftService self;

    /** 定向赠送待确认有效期（小时） */
    private static final int PENDING_CONFIRM_HOURS = 72;

    /** 批量响应上限 */
    private static final int BATCH_RESPOND_LIMIT = 20;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ItemGiftRspVO createGift(ItemGiftReqVO reqVO, String userId) {
        return this.createGift(reqVO, userId, LineageService.OPERATOR_USER);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ItemGiftRspVO createGift(ItemGiftReqVO reqVO, String userId, String operator) {
        // 参数级校验优先：定向赠送必须指定接收人且不能赠给自己
        boolean directGift = GiftTypeEnum.DIRECT.getCode() == reqVO.getGiftType();
        if (directGift) {
            if (StrUtil.isBlank(reqVO.getReceiverUserId())) {
                throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
            }
            if (userId.equals(reqVO.getReceiverUserId())) {
                throw new AppException(ExceptionEnum.GIFT_SELF_NOT_ALLOWED);
            }
        }
        // 在途/待确认转移的物品锁定：不可赠送
        Long activeCount = itemStorageInMapper.selectCount(
                new LambdaQueryWrapper<ItemStorageIn>()
                        .eq(ItemStorageIn::getItemId, reqVO.getItemId())
                        .in(ItemStorageIn::getStatus, StorageInConstant.ACTIVE_STATUSES));
        if (activeCount != null && activeCount > 0) {
            throw new AppException(ExceptionEnum.ITEM_IN_TRANSIT);
        }
        // 流转要约锁定期：不可赠送（要约失效/拒绝/撤回/确认后解锁）
        if (itemFlowService.locked(reqVO.getItemId())) {
            throw new AppException(ExceptionEnum.ITEM_FLOW_OFFERED);
        }
        // 待确认赠送锁：物品存在待确认单期间不可再次赠送（解锁依赖 接收/拒绝/撤回/过期翻转）
        if (hasPendingConfirmLock(reqVO.getItemId())) {
            throw new AppException(ExceptionEnum.ITEM_IN_TRANSIT);
        }
        ItemUserInventory inventory = itemUserInventoryService.queryUserItem(userId, reqVO.getItemId());
        if (ObjectUtil.isEmpty(inventory)) {
            throw new AppException(ExceptionEnum.ITEM_NOT_EXIST);
        }

        int inventoryQuantity = ObjectUtil.isEmpty(inventory.getQuantity()) ? 0 : inventory.getQuantity();
        if (reqVO.getQuantity() > inventoryQuantity) {
            throw new AppException(ExceptionEnum.INSUFFICIENT_QUANTITY);
        }

        if (directGift) {
            // 接收方接收赠送开关校验：关闭则无法收到赠送（OpenAPI/MCP 链路同走此 service 自动生效）
            AppUser receiver = appUserService.getById(reqVO.getReceiverUserId());
            if (ObjectUtil.isEmpty(receiver)) {
                throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
            }
            if (receiver.getGiftReceiveEnabled() != null && receiver.getGiftReceiveEnabled() == 0) {
                throw new AppException(ExceptionEnum.GIFT_RECEIVER_CLOSED);
            }
        }

        ItemGift itemGift = new ItemGift();
        itemGift.setGiftType(reqVO.getGiftType());
        // 确认制：定向赠送创建后进入待确认，接收方响应后才转移；公开码赠送保持领取即确认
        itemGift.setStatus(directGift
                ? GiftStatusEnum.PENDING_CONFIRM.getCode()
                : GiftStatusEnum.PENDING.getCode());
        itemGift.setSenderUserId(userId);
        itemGift.setReceiverUserId(reqVO.getReceiverUserId());
        itemGift.setItemId(reqVO.getItemId());
        // localId 服务端派生（不再信任入参）：itemId → tbl_item_sync 权威 localId
        org.jeecg.modules.app.entity.ItemSync giftSync = itemSyncService.getItemSyncByItemId(reqVO.getItemId());
        itemGift.setLocalId(giftSync == null ? null : giftSync.getLocalId());
        itemGift.setInventoryId(inventory.getId());
        itemGift.setTotalQuantity(reqVO.getQuantity());
        itemGift.setReceivedQuantity(0);
        itemGift.setRemark(reqVO.getRemark());
        itemGift.setCreateTime(new Date());
        itemGift.setUpdateTime(new Date());
        itemGift.setValidStartTime(new Date());
        itemGift.setValidEndTime(DateUtil.offsetDay(new Date(), 999));
        if (directGift) {
            // 待确认有效期 72h：过期惰性翻转退库存（P2 口径）
            itemGift.setValidEndTime(DateUtil.offsetHour(new Date(), PENDING_CONFIRM_HOURS));
        }
        if (GiftTypeEnum.PUBLIC.getCode() == reqVO.getGiftType()) {
            itemGift.setGiftCode(generateGiftCode());
            itemGift.setQrCode(generateQrCode(itemGift.getGiftCode()));
            itemGift.setValidStartTime(new Date());
            itemGift.setValidEndTime(reqVO.getValidEndTime());
            itemGift.setPerLimit(ObjectUtil.isEmpty(reqVO.getPerLimit()) ? 1 : reqVO.getPerLimit());
        }

        this.save(itemGift);

        inventory.setQuantity(inventoryQuantity - reqVO.getQuantity());
        itemUserInventoryService.updateItemById(inventory);

        // 扣减赠出方本人的 sync 行：同 itemId 存在多用户行（他人已接收持有）时
        // getItemSyncByItemId(limit 1) 会取错行误改他人数据，必须按 localId+userId 限定
        ItemSync itemSync = StrUtil.isNotBlank(itemGift.getLocalId())
                ? itemSyncService.getItemSyncByLocalIdAndUserId(itemGift.getLocalId(), userId)
                : itemSyncService.getItemSyncByItemId(reqVO.getItemId());
        if (ObjectUtil.isNotEmpty(itemSync)) {
            itemSync.setQuantity(inventory.getQuantity());
            if (inventory.getQuantity() <= 0) {
                itemSync.setStatus(SyncStatusEnum.DESTROYED.getCode());
            }
            itemSyncService.updateById(itemSync);
        }

        // MIP 流转账本：赠送发出（custody 挪出到托管；幂等键=赠送单）
        lineageService.append(new org.jeecg.modules.app.entity.ItemLineage()
                .setLocalId(itemGift.getLocalId())
                .setItemId(itemGift.getItemId())
                .setEventType(MipEventType.GIFT_OUT.getCode())
                .setFromUid(LineageService.hashUid(userId))
                .setToUid(GiftTypeEnum.DIRECT.getCode() == itemGift.getGiftType()
                        ? LineageService.hashUid(itemGift.getReceiverUserId()) : null)
                .setOperator(operator)
                .setQty(reqVO.getQuantity())
                .setIdempotencyKey("gift_out:" + itemGift.getId()));

        // F1 运营统计：赠送发出（withCode: 是否兑换码赠送）
        statsEventService.fire("gift_sent", userId, new com.alibaba.fastjson.JSONObject()
                .fluentPut("withCode", GiftTypeEnum.PUBLIC.getCode() == reqVO.getGiftType()));

        ItemGiftRspVO rspVO = BeanUtil.copyProperties(itemGift, ItemGiftRspVO.class);
        if (directGift) {
            // 确认制：响应携带状态/有效期/接收人昵称（App 成功反馈弹层使用）
            rspVO.setReceiverNickname(getDisplayNickname(appUserService.getById(itemGift.getReceiverUserId())));
        }
        return rspVO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> receiveGift(ReceiveGiftReqVO reqVO, String userId) {
        ItemGift itemGift = null;

        if (ObjectUtil.isNotEmpty(reqVO.getGiftCode())) {
            itemGift = this.getGiftByCode(reqVO.getGiftCode());
        } else if (ObjectUtil.isNotEmpty(reqVO.getGiftId())) {
            itemGift = this.getById(reqVO.getGiftId());
        }

        if (ObjectUtil.isEmpty(itemGift)) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }

        if (GiftStatusEnum.CANCELLED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_CANCELLED);
        }

        if (GiftStatusEnum.EXPIRED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_EXPIRED);
        }

        if (GiftStatusEnum.REJECTED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_NOT_PENDING_CONFIRM);
        }

        if (GiftStatusEnum.PENDING_CONFIRM.getCode() == itemGift.getStatus()) {
            // 确认制：定向赠送待确认单必须走 respond 接口接收/拒绝，不可直接领取
            throw new AppException(ExceptionEnum.GIFT_NOT_PENDING_CONFIRM);
        }

        if (GiftStatusEnum.FULL_RECEIVED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_RECEIVED);
        }

        Date now = new Date();
        if (ObjectUtil.isNotEmpty(itemGift.getValidEndTime()) && now.after(itemGift.getValidEndTime())) {
            // 过期翻转 + 退回库存（修复原仅翻状态不退库存问题，G1/T6）
            expireIfNeeded(itemGift);
            throw new AppException(ExceptionEnum.GIFT_EXPIRED);
        }

        if (GiftTypeEnum.DIRECT.getCode() == itemGift.getGiftType()) {
            if (!userId.equals(itemGift.getReceiverUserId())) {
                throw new AppException(ExceptionEnum.GIFT_NOT_BELONG_TO_USER);
            }
            // 领取全部数量物品
            reqVO.setQuantity(itemGift.getTotalQuantity());
        } else {
            if (itemGift.getPerLimit() != null && itemGift.getPerLimit() > 0) {
                int receivedCount = countUserReceivedGift(itemGift.getId(), userId);
                if (receivedCount >= itemGift.getPerLimit()) {
                    throw new AppException(ExceptionEnum.GIFT_PER_LIMIT_EXCEEDED);
                }
            }
            if (itemGift.getPerLimit() == null || itemGift.getPerLimit() == 0) {
                throw new AppException(ExceptionEnum.GIFT_PER_LIMIT_EXCEEDED);
            }
            // 领取数量不得超过限制数量
            if (reqVO.getQuantity() > itemGift.getPerLimit()) {
                throw new AppException(ExceptionEnum.GIFT_PER_LIMIT_EXCEEDED);
            }
        }

        int receiveQuantity = ObjectUtil.isEmpty(reqVO.getQuantity()) ? 1 : reqVO.getQuantity();
        int remainQuantity = itemGift.getTotalQuantity() - itemGift.getReceivedQuantity();

        if (receiveQuantity > remainQuantity) {
            throw new AppException(ExceptionEnum.GIFT_INSUFFICIENT_QUANTITY);
        }

        ItemSync itemSync = itemSyncService.getItemSyncByItemId(itemGift.getItemId());
        if (ObjectUtil.isEmpty(itemSync)) {
            throw new AppException(ExceptionEnum.ITEM_NOT_EXIST);
        }

        ItemInfo itemInfo = itemInfoService.getById(itemGift.getItemId());
        if (ObjectUtil.isEmpty(itemInfo)) {
            throw new AppException(ExceptionEnum.ITEM_NOT_EXIST);
        }

        // 口径（2026-12-07）：itemId 全局唯一、创建成功后归持有者维护——接收方首次持有该 localId
        // 时生成专属 itemId（复制线上物品），线上与各端统一按 itemId 唯一实例维护，localId 仅作血缘；
        // 「退回恢复」与「新增上传申请同步」两场景例外，按 localId+userId 精确命中
        ItemUserInventory userInventory;
        ItemSync userItemSync = itemSyncService.getItemSyncByLocalIdAndUserId(itemGift.getLocalId(), userId);
        String heldItemId;
        if (ObjectUtil.isEmpty(userItemSync)) {
            // 首次持有：复制线上物品为接收方专属实例（新 itemId），localId 保持血缘
            ItemInfo receiveInfo = new ItemInfo();
            BeanUtil.copyProperties(itemInfo, receiveInfo);
            receiveInfo.setId(null);
            receiveInfo.setUserId(userId);
            receiveInfo.setQuantity(receiveQuantity);
            receiveInfo.setCreateTime(new Date());
            receiveInfo.setUpdateTime(new Date());
            itemInfoService.save(receiveInfo);
            heldItemId = String.valueOf(receiveInfo.getId());

            userInventory = new ItemUserInventory();
            userInventory.setItemId(heldItemId);
            userInventory.setUserId(userId);
            userInventory.setQuantity(receiveQuantity);
            userInventory.setStatus(0);
            userInventory.setIsDrop(0);
            userInventory.setIsSync(0);
            userInventory.setCreateTime(new Date());
            userInventory.setGetTime(new Date());
            itemUserInventoryService.save(userInventory);

            ItemSync newItemSync = new ItemSync();
            BeanUtil.copyProperties(itemSync, newItemSync);
            newItemSync.setId(null);
            newItemSync.setItemId(heldItemId);
            newItemSync.setUserId(userId);
            newItemSync.setQuantity(receiveQuantity);
            newItemSync.setSyncStatus(SyncStatusEnum.UNSYNCED.getCode());
            // 源记录可能是赠出方的销毁行：领取方副本必须重置为有效状态并挂接自己的库存
            newItemSync.setStatus(SyncStatusEnum.SUCCESS.getCode());
            newItemSync.setInventoryId(userInventory.getId());
            newItemSync.setVersion(1);
            newItemSync.setCreateTime(new Date());
            newItemSync.setUpdateTime(new Date());
            itemSyncService.save(newItemSync);
        } else {
            // 已持有同源物品：合并到既有实例，数量累加；销毁行（全量赠出后）随回流转恢复有效
            heldItemId = userItemSync.getItemId();
            userInventory = itemUserInventoryService.queryUserItem(userId, heldItemId);
            if (ObjectUtil.isEmpty(userInventory)) {
                userInventory = new ItemUserInventory();
                userInventory.setItemId(heldItemId);
                userInventory.setUserId(userId);
                userInventory.setQuantity(receiveQuantity);
                userInventory.setStatus(0);
                userInventory.setIsDrop(0);
                userInventory.setIsSync(0);
                userInventory.setCreateTime(new Date());
                userInventory.setGetTime(new Date());
                itemUserInventoryService.save(userInventory);
                // 补挂库存（sync 行存在但库存行缺失的脏数据兜底）
                userItemSync.setInventoryId(userInventory.getId());
            } else {
                userInventory.setQuantity(userInventory.getQuantity() + receiveQuantity);
                itemUserInventoryService.updateItemById(userInventory);
            }
            userItemSync.setQuantity(userItemSync.getQuantity() + receiveQuantity);
            if (userItemSync.getStatus() != null
                    && SyncStatusEnum.DESTROYED.getCode() == userItemSync.getStatus()) {
                userItemSync.setStatus(SyncStatusEnum.SUCCESS.getCode());
            }
            userItemSync.setUpdateTime(new Date());
            itemSyncService.updateById(userItemSync);
        }

        itemGift.setReceivedQuantity(itemGift.getReceivedQuantity() + receiveQuantity);
        if (itemGift.getReceivedQuantity() >= itemGift.getTotalQuantity()) {
            itemGift.setStatus(GiftStatusEnum.FULL_RECEIVED.getCode());
        } else {
            itemGift.setStatus(GiftStatusEnum.PARTIAL_RECEIVED.getCode());
        }
        itemGift.setUpdateTime(new Date());
        this.updateById(itemGift);

        // MIP 流转账本：赠送领取（custody 交接；幂等键=赠送单+领取人+第N次领取）
        int receiveSeq = countUserReceivedGift(itemGift.getId(), userId) + 1;
        saveGiftReceiveRecord(itemGift.getId(), userId, receiveQuantity);
        lineageService.append(new org.jeecg.modules.app.entity.ItemLineage()
                .setLocalId(itemGift.getLocalId())
                .setItemId(heldItemId)
                .setEventType(MipEventType.GIFT_IN.getCode())
                .setFromUid(LineageService.hashUid(itemGift.getSenderUserId()))
                .setToUid(LineageService.hashUid(userId))
                .setOperator(LineageService.OPERATOR_USER)
                .setQty(receiveQuantity)
                .setIdempotencyKey("gift_in:" + itemGift.getId() + ":" + userId + ":" + receiveSeq));

        // 自建仓实物：领取即赠送完成（归属已转移），自动创建发运单（快递寄送，待接收方确认落仓）
        // 发运单 itemId/仓信息记赠出方原实例（寄件方侧），签收后由 resolveMoveItemId 迁接收方专属实例
        String shipRecordId = null;
        String shipDepositNo = null;
        ItemInfo info = itemInfoService.getById(itemGift.getItemId());
        if (info != null && info.getStationType() != null && info.getStationType() == 3
                && StrUtil.isNotBlank(info.getStationId())) {
            ItemStorageIn ship = new ItemStorageIn()
                    .setUserId(itemGift.getSenderUserId())
                    .setItemId(itemGift.getItemId())
                    .setLocalId(itemGift.getLocalId())
                    .setInventoryId(userInventory.getId())
                    .setStationId(info.getStationId())
                    .setSource(StorageInConstant.SOURCE_STORAGE)
                    .setBizType(StorageInConstant.BIZ_MOVE)
                    .setStatus(StorageInConstant.ST_MOVE_WAIT_RECEIVE)
                    .setReceiverUserId(userId)
                    .setGiftId(itemGift.getId())
                    .setQuantity(receiveQuantity)
                    .setCreateTime(new Date())
                    .setUpdateTime(new Date());
            itemStorageInMapper.insert(ship);
            ship.setDepositNo(StorageInConstant.buildDepositNo(ship.getId()));
            itemStorageInMapper.updateById(ship);
            shipRecordId = String.valueOf(ship.getId());
            shipDepositNo = ship.getDepositNo();
        }
        Map<String, Object> data = new HashMap<>();
        data.put("shipRecordId", shipRecordId);
        data.put("shipDepositNo", shipDepositNo);
        return data;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean cancelGift(String giftId, String userId) {
        ItemGift itemGift = this.getById(giftId);
        if (ObjectUtil.isEmpty(itemGift)) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }

        if (!userId.equals(itemGift.getSenderUserId())) {
            throw new AppException(ExceptionEnum.GIFT_NOT_BELONG_TO_USER);
        }

        // 惰性过期翻转（待确认单到期先翻转退库存）
        expireIfNeeded(itemGift);

        if (GiftStatusEnum.CANCELLED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_ALREADY_CANCELLED);
        }

        if (GiftStatusEnum.FULL_RECEIVED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_ALREADY_RECEIVED);
        }

        if (GiftStatusEnum.REJECTED.getCode() == itemGift.getStatus()
                || GiftStatusEnum.EXPIRED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_NOT_PENDING_CONFIRM);
        }

        // 并发防护：仅待领取/待确认可撤回（条件更新抢占处理权，失败即状态已被其他事务变更）
        boolean locked = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, giftId)
                .in(ItemGift::getStatus, GiftStatusEnum.PENDING.getCode(), GiftStatusEnum.PENDING_CONFIRM.getCode())
                .set(ItemGift::getUpdateTime, new Date()));
        if (!locked) {
            throw new AppException(ExceptionEnum.GIFT_NOT_PENDING_CONFIRM);
        }

        returnRemainingStock(itemGift);

        itemGift.setStatus(GiftStatusEnum.CANCELLED.getCode());
        itemGift.setCancelTime(new Date());
        itemGift.setUpdateTime(new Date());
        this.updateById(itemGift);

        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> respondGift(String giftId, String action, String userId) {
        ItemGift itemGift = this.getById(giftId);
        if (ObjectUtil.isEmpty(itemGift)) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }
        // 仅接收方本人可响应
        if (!userId.equals(itemGift.getReceiverUserId())) {
            throw new AppException(ExceptionEnum.GIFT_NOT_BELONG_TO_USER);
        }
        if (itemGift.getGiftType() == null || GiftTypeEnum.DIRECT.getCode() != itemGift.getGiftType()) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }

        // 惰性过期翻转（72h 未响应 → EXPIRED + 退库存）
        expireIfNeeded(itemGift);

        // 并发防护：条件更新抢占处理权（接收 vs 撤回 vs 过期 竞态）
        // accept：状态 5→0（确认通过转为待领取），随后 receiveGift 全额入账推进到 2；
        // 条件更新失败即状态已被其他事务变更
        boolean locked = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, giftId)
                .eq(ItemGift::getStatus, GiftStatusEnum.PENDING_CONFIRM.getCode())
                .set(ItemGift::getStatus, "accept".equals(action)
                        ? GiftStatusEnum.PENDING.getCode() : GiftStatusEnum.PENDING_CONFIRM.getCode())
                .set(ItemGift::getUpdateTime, new Date()));
        if (!locked) {
            throw new AppException(ExceptionEnum.GIFT_NOT_PENDING_CONFIRM);
        }

        if ("accept".equals(action)) {
            // 接收：复用领取内核（全额入账 + 账本 + 实物生成发运单待寄送）
            ReceiveGiftReqVO reqVO = new ReceiveGiftReqVO();
            reqVO.setGiftId(giftId);
            return receiveGift(reqVO, userId);
        }
        if ("reject".equals(action)) {
            // 拒绝：退回库存解锁 + 终态 REJECTED（不补账，与 cancelGift 口径一致 P5）
            returnRemainingStock(itemGift);
            itemGift.setStatus(GiftStatusEnum.REJECTED.getCode());
            itemGift.setUpdateTime(new Date());
            this.updateById(itemGift);
            Map<String, Object> data = new HashMap<>();
            data.put("giftId", giftId);
            data.put("status", GiftStatusEnum.REJECTED.getCode());
            return data;
        }
        throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
    }

    @Override
    public List<Map<String, Object>> batchRespond(List<String> giftIds, String action, String userId) {
        if (CollectionUtil.isEmpty(giftIds)) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
        if (giftIds.size() > BATCH_RESPOND_LIMIT) {
            throw new AppException(ExceptionEnum.GIFT_RECEIVE_LIMIT_EXCEEDED);
        }
        if (!"accept".equals(action) && !"reject".equals(action)) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (String giftId : giftIds) {
            Map<String, Object> item = new HashMap<>();
            item.put("giftId", giftId);
            try {
                // 逐条独立事务：单条失败不影响其余（self 代理触发 @Transactional）
                Map<String, Object> data = self.respondGift(giftId, action, userId);
                item.put("success", true);
                item.put("status", data.getOrDefault("status", GiftStatusEnum.FULL_RECEIVED.getCode()));
            } catch (Exception e) {
                item.put("success", false);
                item.put("message", e.getMessage());
            }
            results.add(item);
        }
        return results;
    }

    @Override
    public boolean expireIfNeeded(ItemGift gift) {
        if (gift == null
                || gift.getStatus() == null
                || GiftStatusEnum.PENDING_CONFIRM.getCode() != gift.getStatus()
                || gift.getValidEndTime() == null) {
            return false;
        }
        Date now = new Date();
        if (!now.after(gift.getValidEndTime())) {
            return false;
        }
        // 条件更新翻转：并发下仅一个事务翻转成功，成功者负责退库存（避免重复退回）
        boolean flipped = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, gift.getId())
                .eq(ItemGift::getStatus, GiftStatusEnum.PENDING_CONFIRM.getCode())
                .set(ItemGift::getStatus, GiftStatusEnum.EXPIRED.getCode())
                .set(ItemGift::getUpdateTime, now));
        if (flipped) {
            returnRemainingStock(gift);
        }
        return flipped;
    }

    @Override
    public boolean hasPendingConfirmLock(String itemId) {
        if (ObjectUtil.isEmpty(itemId)) {
            return false;
        }
        Long count = this.lambdaQuery()
                .eq(ItemGift::getItemId, itemId)
                .eq(ItemGift::getStatus, GiftStatusEnum.PENDING_CONFIRM.getCode())
                .count();
        return count != null && count > 0;
    }

    @Override
    public long countPendingConfirm(String receiverUserId) {
        Long count = this.lambdaQuery()
                .eq(ItemGift::getReceiverUserId, receiverUserId)
                .eq(ItemGift::getGiftType, GiftTypeEnum.DIRECT.getCode())
                .eq(ItemGift::getStatus, GiftStatusEnum.PENDING_CONFIRM.getCode())
                .count();
        return count == null ? 0 : count;
    }

    @Override
    public Map<String, Object> queryReceiverProfile(String receiverUserId) {
        AppUser receiver = appUserService.getById(receiverUserId);
        if (ObjectUtil.isEmpty(receiver)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        Map<String, Object> data = new HashMap<>();
        data.put("userId", receiver.getId());
        data.put("nickname", getDisplayNickname(receiver));
        data.put("avatar", receiver.getAvatar());
        data.put("intro", receiver.getIntro());
        // 开关状态：关闭时 App 端提前置灰并提示，服务端 createGift 二次校验兜底
        data.put("giftReceiveEnabled",
                receiver.getGiftReceiveEnabled() == null ? 1 : receiver.getGiftReceiveEnabled());
        return data;
    }

    /** 退回剩余托管库存并恢复同步状态（撤回/拒绝/过期翻转共用） */
    private void returnRemainingStock(ItemGift itemGift) {
        int remainQuantity = itemGift.getTotalQuantity()
                - (itemGift.getReceivedQuantity() == null ? 0 : itemGift.getReceivedQuantity());

        if (remainQuantity > 0) {
            String senderUserId = itemGift.getSenderUserId();
            ItemUserInventory inventory = itemUserInventoryService.queryUserItem(senderUserId, itemGift.getItemId());
            if (ObjectUtil.isEmpty(inventory)) {
                inventory = new ItemUserInventory();
                inventory.setItemId(itemGift.getItemId());
                inventory.setUserId(senderUserId);
                inventory.setQuantity(remainQuantity);
                inventory.setStatus(0);
                inventory.setIsDrop(0);
                inventory.setIsSync(0);
                inventory.setCreateTime(new Date());
                inventory.setGetTime(new Date());
                itemUserInventoryService.save(inventory);
            } else {
                inventory.setQuantity(inventory.getQuantity() + remainQuantity);
                itemUserInventoryService.updateItemById(inventory);
            }

            // 恢复赠出方本人的 sync 行：按 localId+userId 限定，防止多用户行时取错行
            ItemSync itemSync = StrUtil.isNotBlank(itemGift.getLocalId())
                    ? itemSyncService.getItemSyncByLocalIdAndUserId(itemGift.getLocalId(), senderUserId)
                    : itemSyncService.getItemSyncByItemId(itemGift.getItemId());
            if (ObjectUtil.isNotEmpty(itemSync)) {
                // 数量回补（与 inventory 一致：创建扣减 → 退回补回）；销毁行随回流转恢复「正常」
                // （status 语义见 ItemStatusEnum：0 临时 / 1 正常 / 3 销毁）
                itemSync.setQuantity((itemSync.getQuantity() == null ? 0 : itemSync.getQuantity()) + remainQuantity);
                if (itemSync.getStatus() != null && itemSync.getStatus() == 3) {
                    itemSync.setStatus(ItemStatusEnum.NORMAL.getCode());
                }
                itemSync.setUpdateTime(new Date());
                itemSyncService.updateById(itemSync);
            }
        }
    }

    @Override
    public Page<ItemGiftListVO> queryGiftList(Page<ItemGift> page, String userId, Integer type) {
        return queryGiftList(page, userId, type, null);
    }

    @Override
    public Page<ItemGiftListVO> queryGiftList(Page<ItemGift> page, String userId, Integer type, Integer status) {
        LambdaQueryWrapper<ItemGift> queryWrapper = new LambdaQueryWrapper<>();

        // 收件箱：仅待确认的定向赠送（过滤掉公开领取记录）
        if (type != null && type == 2 && status != null) {
            queryWrapper.eq(ItemGift::getReceiverUserId, userId)
                    .eq(ItemGift::getGiftType, GiftTypeEnum.DIRECT.getCode())
                    .eq(ItemGift::getStatus, status)
                    .orderByDesc(ItemGift::getCreateTime);
            Page<ItemGift> resultPage = this.page(page, queryWrapper);
            return buildGiftListVOPage(resultPage);
        }

        if (type != null && type == 1) {
            // 我送出的
            queryWrapper.eq(ItemGift::getSenderUserId, userId);
        } else if (type != null && type == 2) {
            // 我收到的：定向赠送给我的 + 我领取过的赠送（领取明细反查，含公开赠送多人领取）
            queryWrapper.and(w -> w.eq(ItemGift::getReceiverUserId, userId)
                    .eq(ItemGift::getGiftType, GiftTypeEnum.DIRECT.getCode()));
            LambdaQueryWrapper<ItemGiftReceive> receiveWrapper = new LambdaQueryWrapper<>();
            receiveWrapper.eq(ItemGiftReceive::getUserId, userId);
            List<ItemGiftReceive> receiveList = itemGiftReceiveMapper.selectList(receiveWrapper);
            List<String> receivedGiftIds = receiveList.stream()
                    .map(ItemGiftReceive::getGiftId)
                    .filter(ObjectUtil::isNotEmpty)
                    .distinct()
                    .collect(Collectors.toList());
            if (CollectionUtil.isNotEmpty(receivedGiftIds)) {
                queryWrapper.or(w -> w.in(ItemGift::getId, receivedGiftIds));
            }
        }

        queryWrapper.orderByDesc(ItemGift::getCreateTime);
        Page<ItemGift> resultPage = this.page(page, queryWrapper);
        return buildGiftListVOPage(resultPage);
    }

    /** 赠送记录分页 → VO 分页（含双方昵称头像组装） */
    private Page<ItemGiftListVO> buildGiftListVOPage(Page<ItemGift> resultPage) {
        Page<ItemGiftListVO> voPage = new Page<>(resultPage.getCurrent(), resultPage.getSize(), resultPage.getTotal());
        List<ItemGiftListVO> voList = new java.util.ArrayList<>();
        Set<String> userIds = new HashSet<>();

        for (ItemGift gift : resultPage.getRecords()) {
            ItemGiftListVO vo = convertGiftVO(gift);

            if (ObjectUtil.isNotEmpty(gift.getSenderUserId())) {
                userIds.add(gift.getSenderUserId());
            }
            if (ObjectUtil.isNotEmpty(gift.getReceiverUserId())) {
                userIds.add(gift.getReceiverUserId());
            }

            voList.add(vo);
        }

        // 批量组装赠送者/接收者昵称与头像，避免循环内逐条查询用户
        if (CollectionUtil.isNotEmpty(userIds)) {
            Map<String, AppUser> userMap = new HashMap<>();
            for (AppUser user : appUserService.listByIds(userIds)) {
                userMap.put(user.getId(), user);
            }
            for (ItemGiftListVO vo : voList) {
                AppUser sender = userMap.get(vo.getSenderUserId());
                vo.setSenderNickname(getDisplayNickname(sender));
                vo.setSenderAvatar(sender == null ? null : sender.getAvatar());
                AppUser receiver = userMap.get(vo.getReceiverUserId());
                vo.setReceiverNickname(getDisplayNickname(receiver));
                vo.setReceiverAvatar(receiver == null ? null : receiver.getAvatar());
            }
        }

        voPage.setRecords(voList);
        return voPage;
    }

    /** 赠送单 → 列表VO 基础转换（类型/状态名 + 物品信息），列表与详情共用 */
    private ItemGiftListVO convertGiftVO(ItemGift gift) {
        ItemGiftListVO vo = cn.hutool.core.bean.BeanUtil.copyProperties(gift, ItemGiftListVO.class);

        if (gift.getGiftType() != null) {
            for (GiftTypeEnum enumItem : GiftTypeEnum.values()) {
                if (enumItem.getCode() == gift.getGiftType()) {
                    vo.setGiftTypeName(enumItem.getName());
                    break;
                }
            }
        }

        if (gift.getStatus() != null) {
            for (GiftStatusEnum enumItem : GiftStatusEnum.values()) {
                if (enumItem.getCode() == gift.getStatus()) {
                    vo.setStatusName(enumItem.getName());
                    break;
                }
            }
        }

        if (ObjectUtil.isNotEmpty(gift.getItemId())) {
            ItemInfo itemInfo = itemInfoService.getById(gift.getItemId());
            vo.setItemInfo(itemInfo);
            if (itemInfo != null) {
                vo.setItemName(itemInfo.getName());
                vo.setItemIcon(itemInfo.getIcon());
                vo.setItemLevel(itemInfo.getLevel());
            }
        }
        return vo;
    }

    @Override
    public ItemGiftListVO queryGiftDetail(String giftId, String currentUserId) {
        ItemGift gift = this.getById(giftId);
        if (gift == null) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }
        // 权限：寄件人/受赠人可见（未领取的公开赠送 receiverUserId 为空，仅寄件人可见）
        boolean isSender = Objects.equals(gift.getSenderUserId(), currentUserId);
        boolean isReceiver = ObjectUtil.isNotEmpty(gift.getReceiverUserId())
                && Objects.equals(gift.getReceiverUserId(), currentUserId);
        if (!isSender && !isReceiver) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }

        // 进详情惰性刷新待确认单过期状态（双方视角一致）
        expireIfNeeded(gift);
        gift = this.getById(giftId);
        isReceiver = ObjectUtil.isNotEmpty(gift.getReceiverUserId())
                && Objects.equals(gift.getReceiverUserId(), currentUserId);

        ItemGiftListVO vo = convertGiftVO(gift);

        // 双方昵称与头像
        Set<String> userIds = new HashSet<>();
        if (ObjectUtil.isNotEmpty(gift.getSenderUserId())) {
            userIds.add(gift.getSenderUserId());
        }
        if (ObjectUtil.isNotEmpty(gift.getReceiverUserId())) {
            userIds.add(gift.getReceiverUserId());
        }
        if (CollectionUtil.isNotEmpty(userIds)) {
            for (AppUser user : appUserService.listByIds(userIds)) {
                if (Objects.equals(user.getId(), gift.getSenderUserId())) {
                    vo.setSenderNickname(getDisplayNickname(user));
                    vo.setSenderAvatar(user.getAvatar());
                } else if (Objects.equals(user.getId(), gift.getReceiverUserId())) {
                    vo.setReceiverNickname(getDisplayNickname(user));
                    vo.setReceiverAvatar(user.getAvatar());
                }
            }
        }

        // 领取记录
        vo.setReceiveRecords(queryGiftReceivers(giftId));

        // 实物发运单（giftId 关联，bizType=2）：按角色裁剪字段（T11 隐私过滤）
        // 赠送人视角：仅验收码/收件码/物流状态/数量/时间；收件地址、落仓信息仅接收方可见
        boolean senderOnlyView = isSender && !isReceiver;
        List<ItemStorageIn> ships = itemStorageInMapper.selectList(new LambdaQueryWrapper<ItemStorageIn>()
                .eq(ItemStorageIn::getGiftId, giftId)
                .eq(ItemStorageIn::getBizType, StorageInConstant.BIZ_MOVE)
                .orderByDesc(ItemStorageIn::getCreateTime));
        List<Map<String, Object>> shipRecords = new ArrayList<>();
        for (ItemStorageIn ship : ships) {
            Map<String, Object> m = new HashMap<>();
            m.put("id", ship.getId());
            m.put("depositNo", ship.getDepositNo());
            m.put("status", ship.getStatus());
            m.put("statusDesc", StorageInConstant.statusDesc(ship.getStatus()));
            m.put("expressNo", ship.getExpressNo());
            m.put("quantity", ship.getQuantity());
            m.put("createTime", ship.getCreateTime());
            // 收件码（快递接口返回的4位数字）双方可见；地址/落仓仅接收方
            org.jeecg.modules.app.entity.KuaidiOrder order = kuaidi100Service.getLatestByRecordId(String.valueOf(ship.getId()));
            if (order != null) {
                m.put("pickCode", order.getPickCode());
                m.put("kuaidinum", order.getKuaidinum());
            }
            if (!senderOnlyView) {
                m.put("receiverStationId", ship.getReceiverStationId());
                m.put("receiverStationType", ship.getReceiverStationType());
            }
            shipRecords.add(m);
        }
        vo.setShipRecords(shipRecords);
        return vo;
    }

    @Override
    public List<ItemGiftReceiveVO> queryGiftReceivers(String giftId) {
        LambdaQueryWrapper<ItemGiftReceive> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ItemGiftReceive::getGiftId, giftId);
        queryWrapper.orderByDesc(ItemGiftReceive::getReceiveTime);
        List<ItemGiftReceive> receiveList = itemGiftReceiveMapper.selectList(queryWrapper);

        List<ItemGiftReceiveVO> voList = new java.util.ArrayList<>();
        if (CollectionUtil.isEmpty(receiveList)) {
            return voList;
        }

        // 批量查询领取者昵称与头像
        Set<String> userIds = new HashSet<>();
        for (ItemGiftReceive receive : receiveList) {
            if (ObjectUtil.isNotEmpty(receive.getUserId())) {
                userIds.add(receive.getUserId());
            }
        }
        Map<String, AppUser> userMap = new HashMap<>();
        if (CollectionUtil.isNotEmpty(userIds)) {
            for (AppUser user : appUserService.listByIds(userIds)) {
                userMap.put(user.getId(), user);
            }
        }

        for (ItemGiftReceive receive : receiveList) {
            ItemGiftReceiveVO vo = new ItemGiftReceiveVO();
            vo.setId(receive.getId());
            vo.setUserId(receive.getUserId());
            vo.setQuantity(receive.getQuantity());
            vo.setReceiveTime(receive.getReceiveTime());
            AppUser user = userMap.get(receive.getUserId());
            if (user != null) {
                vo.setNickname(getDisplayNickname(user));
                vo.setAvatar(user.getAvatar());
            }
            voList.add(vo);
        }
        return voList;
    }

    private String getDisplayNickname(AppUser user) {
        if (user == null) {
            return "";
        }
        return ObjectUtil.isNotEmpty(user.getNickname()) ? user.getNickname() : user.getUsername();
    }

    @Override
    public ItemGift getGiftByCode(String giftCode) {
        LambdaQueryWrapper<ItemGift> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ItemGift::getGiftCode, giftCode);
        queryWrapper.last("limit 1");
        ItemGift itemGift = this.getOne(queryWrapper);
        // 扫码领取需要展示物品信息与赠送人昵称
        if (itemGift != null) {
            if (ObjectUtil.isNotEmpty(itemGift.getItemId())) {
                ItemInfo itemInfo = itemInfoService.getById(itemGift.getItemId());
                if (itemInfo == null && ObjectUtil.isNotEmpty(itemGift.getLocalId())) {
                    ItemSync itemSync = itemSyncService.getItemSyncByLocalIdAndUserId(
                            itemGift.getLocalId(), itemGift.getSenderUserId());
                    if (itemSync != null) {
                        itemInfo = itemInfoService.getById(itemSync.getItemId());
                    }
                }
                itemGift.setItemInfo(itemInfo);
            }
            if (ObjectUtil.isNotEmpty(itemGift.getSenderUserId())) {
                AppUser sender = appUserService.getById(itemGift.getSenderUserId());
                if (sender != null) {
                    String nickname = ObjectUtil.isNotEmpty(sender.getNickname())
                            ? sender.getNickname() : sender.getUsername();
                    itemGift.setSenderNickname(nickname);
                }
            }
        }
        return itemGift;
    }

    private String generateGiftCode() {
        return RandomUtil.randomString(8).toUpperCase();
    }

    private String generateQrCode(String giftCode) {
        return "QR_GIFT_CODE:" + giftCode;
    }

    private int countUserReceivedGift(String giftId, String userId) {
        LambdaQueryWrapper<ItemGiftReceive> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ItemGiftReceive::getGiftId, giftId);
        queryWrapper.eq(ItemGiftReceive::getUserId, userId);
        return Math.toIntExact(itemGiftReceiveMapper.selectCount(queryWrapper));
    }

    private void saveGiftReceiveRecord(String giftId, String userId, int quantity) {
        ItemGiftReceive receiveRecord = new ItemGiftReceive();
        receiveRecord.setGiftId(giftId);
        receiveRecord.setUserId(userId);
        receiveRecord.setQuantity(quantity);
        receiveRecord.setReceiveTime(new Date());
        receiveRecord.setCreateTime(new Date());
        itemGiftReceiveMapper.insert(receiveRecord);
    }

}