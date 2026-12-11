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
import lombok.extern.slf4j.Slf4j;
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
import org.jeecg.modules.app.constant.StationConstant;
import org.jeecg.modules.app.constant.StorageInConstant;
import org.jeecg.modules.app.entity.*;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.entity.warehouse.UserStationBind;
import org.jeecg.modules.app.entity.warehouse.UserStorage;
import org.jeecg.modules.app.entity.warehouse.UserVirtualStation;
import org.jeecg.modules.app.mapper.ItemGiftMapper;
import org.jeecg.modules.app.mapper.ItemGiftReceiveMapper;
import org.jeecg.modules.app.mip.LineageService;
import org.jeecg.modules.app.mip.MipEventType;
import org.jeecg.modules.app.message.constant.MessageConstants;
import org.jeecg.modules.app.message.event.AppMessageEvent;
import org.jeecg.modules.app.service.IAppUserService;
import org.jeecg.modules.app.service.IItemGiftService;
import org.jeecg.modules.app.service.IItemInfoService;
import org.jeecg.modules.app.service.IItemSyncService;
import org.jeecg.modules.app.service.IItemUserInventoryService;
import org.jeecg.modules.app.service.IUserConfigService;
import org.jeecg.modules.app.service.IUserStationBindService;
import org.jeecg.modules.app.service.IUserStorageService;
import org.jeecg.modules.app.service.IUserVirtualStationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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

@Slf4j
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
    private IUserConfigService iUserConfigService;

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

    /** 主站点绑定：领取落仓优先默认主站点真实仓 + 默认实物仓校验（免确认改造 v1.4） */
    @Lazy
    @Autowired
    private IUserStationBindService userStationBindService;

    /** 自建真实仓：默认实物仓判定与领取落仓兜底 */
    @Autowired
    private IUserStorageService userStorageService;

    /** 同步 v2 state 镜像写入（M1-15：赠送写路径尾部追加） */
    @Autowired
    private org.jeecg.modules.app.sync.core.service.SyncStateWriter syncStateWriter;

    /** 虚拟仓：无真实仓时领取落仓兜底（不存在自动初始化） */
    @Autowired
    private IUserVirtualStationService userVirtualStationService;

    /** 消息事件发布：业务节点只发布事件，落库+推送由 AppMessageEventListener 在事务提交后异步处理 */
    @Autowired
    private ApplicationEventPublisher applicationEventPublisher;

    /** 领取有效期默认天数（指定/公开统一口径：validEndTime 未传时兜底 gmt_create + 7 天） */
    private static final int GIFT_VALID_DAYS = 7;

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
        // 托管锁：物品存在托管中（待领取）指定赠送单期间不可再次赠送（解锁依赖 领取/拒绝/撤回/过期翻转）
        if (hasDirectGiftLock(reqVO.getItemId())) {
            throw new AppException(ExceptionEnum.ITEM_IN_TRANSIT);
        }
        ItemUserInventory inventory = itemUserInventoryService.queryUserItem(userId, reqVO.getItemId());
        if (ObjectUtil.isEmpty(inventory)) {
            // 诊断日志：记录校验失败的 userId+itemId 组合，核对 itemId 是否传错归属（临时排查，定位后移除）
            log.warn("[gift-create] 库存校验失败（物品不存在）：uid={} itemId={}", userId, reqVO.getItemId());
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
            // 开关存 tbl_user_config，未设置默认开启
            UserConfig receiverConfig = iUserConfigService.queryConfigByUserId(reqVO.getReceiverUserId());
            Integer receiveEnabled = (receiverConfig == null || receiverConfig.getGiftReceiveEnabled() == null)
                    ? 1 : receiverConfig.getGiftReceiveEnabled();
            if (receiveEnabled == 0) {
                throw new AppException(ExceptionEnum.GIFT_RECEIVER_CLOSED);
            }
        }

        ItemGift itemGift = new ItemGift();
        itemGift.setGiftType(reqVO.getGiftType());
        // 免确认：指定好友赠送创建即待领取（直达收件箱），公开码赠送保持领取即确认
        itemGift.setStatus(GiftStatusEnum.PENDING.getCode());
        itemGift.setReturnStatus(0);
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
        // 领取有效期：指定/公开统一开放配置，未传时兜底 gmt_create + 7 天（端上默认传 7 天）
        itemGift.setValidEndTime(ObjectUtil.isNotEmpty(reqVO.getValidEndTime())
                ? reqVO.getValidEndTime() : DateUtil.offsetDay(new Date(), GIFT_VALID_DAYS));
        if (GiftTypeEnum.PUBLIC.getCode() == reqVO.getGiftType()) {
            itemGift.setGiftCode(generateGiftCode());
            itemGift.setQrCode(generateQrCode(itemGift.getGiftCode()));
            itemGift.setPerLimit(ObjectUtil.isEmpty(reqVO.getPerLimit()) ? 1 : reqVO.getPerLimit());
        }

        this.save(itemGift);

        inventory.setQuantity(inventoryQuantity - reqVO.getQuantity());
        itemUserInventoryService.updateItemById(inventory);

        // 同步赠出方物品档案数量（D-3）：create 即扣库存，info 需与 inventory/sync 一致
        syncInfoQuantity(reqVO.getItemId(), inventory.getQuantity());

        // 扣减赠出方本人的 sync 行：新口径 itemId 全局唯一，按 itemId+userId 精确定位。
        // 不可用 localId+userId：拆分链各实例复制同一 localId，同一用户持有多行同 localId 时
        // limit 1 会取错行（扣根行漏扣实际赠出行）
        ItemSync itemSync = itemSyncService.getItemSyncByItemIdAndUserId(reqVO.getItemId(), userId);
        if (ObjectUtil.isNotEmpty(itemSync)) {
            itemSync.setQuantity(inventory.getQuantity());
            if (inventory.getQuantity() <= 0) {
                itemSync.setStatus(SyncStatusEnum.DESTROYED.getCode());
            }
            itemSyncService.updateById(itemSync);
            // 同步 v2 镜像（M1-15）：赠出清零置毁 / 部分赠送数量同步
            if (inventory.getQuantity() <= 0) {
                syncStateWriter.destroyed(reqVO.getItemId(), userId);
            } else {
                syncStateWriter.quantityFromV1(reqVO.getItemId(), userId, inventory.getQuantity());
            }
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

        // 消息通知（S8）：指定赠送通知接收人（公开单无固定接收人不通知）
        if (directGift) {
            publishAppMessageEvent(new AppMessageEvent()
                    .setUserId(reqVO.getReceiverUserId())
                    .setMsgType(MessageConstants.MSG_TYPE_GIFT)
                    .setTitle("收到物品赠送")
                    .setContent(String.format("%s 向你赠送了 %d 件物品《%s》，点击查看详情并确认领取。",
                            getDisplayNickname(appUserService.getById(userId)),
                            reqVO.getQuantity(), getItemDisplayName(reqVO.getItemId())))
                    .setBizType(MessageConstants.BIZ_TYPE_GIFT_CREATE)
                    .setBizId(itemGift.getId())
                    .setJumpRoute("giftDetail:" + itemGift.getId()));
        }

        ItemGiftRspVO rspVO = BeanUtil.copyProperties(itemGift, ItemGiftRspVO.class);
        if (directGift) {
            // 免确认：响应携带状态/有效期/接收人昵称（App 成功反馈弹层使用）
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
            throw new AppException(ExceptionEnum.GIFT_REJECTED);
        }

        if (GiftStatusEnum.GIFT_FAILED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_FAILED);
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

        // 实物校验（免确认改造 v1.4）：实物物品要求受赠人已设置默认实物仓。
        // 实物等价判定口径：需真实仓落仓的物品视为实物（物品当前落于真实站点仓/自建真实仓）
        if (isPhysicalItem(itemInfo) && !hasDefaultRealStorage(userId)) {
            if (GiftTypeEnum.DIRECT.getCode() == itemGift.getGiftType()) {
                // 指定单：整单赠送失败——独立事务置 7 + returnStatus=1（托管物退回赠送人收件箱），
                // 与领取同一调用链内先行落库（不受外层事务回滚影响），失败单不再可领
                self.markGiftFailed(itemGift.getId());
                throw new AppException(ExceptionEnum.GIFT_RECEIVER_NO_DEFAULT_REAL_STORAGE);
            }
            // 公开单：仅该领取人报错，单据状态不变，其他用户可继续领取
            throw new AppException(ExceptionEnum.GIFT_RECEIVER_NO_DEFAULT_REAL_STORAGE);
        }

        // 口径（2026-12-08）：接收（含转赠回流）一律不跨单合并（物品赠出后可能被修改，
        // 内容以各实例为准）；仅同一赠送单多批领取合并到首批实例
        //（tbl_item_gift_receive.item_id 定位，数量累加、内容以首批为准）
        ItemUserInventory userInventory;
        ItemSync userItemSync = findPriorReceivedSync(itemGift.getId(), userId);
        String heldItemId;
        if (ObjectUtil.isEmpty(userItemSync)) {
            // 首领：复制线上物品为接收方专属实例（新 itemId）
            ItemInfo receiveInfo = new ItemInfo();
            BeanUtil.copyProperties(itemInfo, receiveInfo);
            receiveInfo.setId(null);
            receiveInfo.setUserId(userId);
            receiveInfo.setQuantity(receiveQuantity);
            receiveInfo.setCreateTime(new Date());
            receiveInfo.setUpdateTime(new Date());
            if (GiftTypeEnum.DIRECT.getCode() == itemGift.getGiftType()) {
                // 指定单整单领取直接入库受赠人仓：沿用建档落仓口径
                //（优先默认主站点真实仓，其次默认自建真实仓，否则虚拟仓）
                fillReceiverDefaultStation(receiveInfo, userId);
            }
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
            // 同步 v2 镜像（M1-15）：领取新建 → state 存活行（uid=领取方）
            syncStateWriter.putFromV1(heldItemId, userId,
                    org.jeecg.modules.app.sync.core.service.SyncStateWriter.toJsonPayload(newItemSync));
        } else {
            // 同单多批领取：合并到首批实例，数量累加；销毁行（全量赠出后）随回流转恢复有效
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

            // 同步接收方物品档案数量（D-3）：合并领取累加时 info 需与 inventory/sync 一致
            syncInfoQuantity(heldItemId, userItemSync.getQuantity());
            // 同步 v2 镜像（M1-15）：合并领取（含销毁行复活）→ state 存活行
            syncStateWriter.putFromV1(heldItemId, userId,
                    org.jeecg.modules.app.sync.core.service.SyncStateWriter.toJsonPayload(userItemSync));
        }

        // 原子领取 CAS：仅待领取/部分领取可入账，数量与状态在 SQL 内原子推进（防并发超领）；
        // 撤回已翻转状态（停止领取）时此处 0 行 → 领取被拒
        boolean claimed = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, itemGift.getId())
                .in(ItemGift::getStatus, GiftStatusEnum.PENDING.getCode(),
                        GiftStatusEnum.PARTIAL_RECEIVED.getCode())
                .setSql("received_quantity = received_quantity + " + receiveQuantity
                        + ", status = IF(received_quantity + " + receiveQuantity
                        + " >= total_quantity, " + GiftStatusEnum.FULL_RECEIVED.getCode()
                        + ", " + GiftStatusEnum.PARTIAL_RECEIVED.getCode() + ")")
                .set(ItemGift::getUpdateTime, new Date()));
        if (!claimed) {
            throw new AppException(ExceptionEnum.GIFT_CANCELLED);
        }

        // MIP 流转账本：赠送领取（custody 交接；幂等键=赠送单+领取人+第N次领取）
        int receiveSeq = countUserReceivedGift(itemGift.getId(), userId) + 1;
        saveGiftReceiveRecord(itemGift.getId(), userId, receiveQuantity, heldItemId);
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
        // 消息通知（S8）：领取成功通知赠送人（bizId 带领取人+批次序号，同单多批领取各自成条）
        String receiveItemName = withQuantity(getItemDisplayName(itemGift.getItemId()), receiveQuantity);
        publishAppMessageEvent(new AppMessageEvent()
                .setUserId(itemGift.getSenderUserId())
                .setMsgType(MessageConstants.MSG_TYPE_GIFT)
                .setTitle("赠送已被领取")
                .setContent(String.format("你赠送的《%s》已被 %s 领取。",
                        receiveItemName, getDisplayNickname(appUserService.getById(userId))))
                .setBizType(MessageConstants.BIZ_TYPE_GIFT_RECEIVE)
                .setBizId(itemGift.getId() + ":" + userId + ":" + receiveSeq)
                .setJumpRoute("giftDetail:" + itemGift.getId()));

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

        // 惰性过期翻转（到期先翻转 4 + 退回标记，撤回随报错终止）
        expireIfNeeded(itemGift);

        if (GiftStatusEnum.CANCELLED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_ALREADY_CANCELLED);
        }

        if (GiftStatusEnum.FULL_RECEIVED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_ALREADY_RECEIVED);
        }

        if (GiftStatusEnum.REJECTED.getCode() == itemGift.getStatus()
                || GiftStatusEnum.EXPIRED.getCode() == itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_STATUS_NOT_ALLOWED);
        }

        // 可撤回状态：指定赠送仅待领取（0）可整单撤回；公开赠送待领取（0）整单撤回、
        // 部分领取（1）撤回剩余库存（部分领取仅公开赠送存在，指定单整单领取不经过此态）
        boolean directGift = GiftTypeEnum.DIRECT.getCode() == itemGift.getGiftType();
        List<Integer> cancellableStatuses = directGift
                ? java.util.Collections.singletonList(GiftStatusEnum.PENDING.getCode())
                : java.util.Arrays.asList(GiftStatusEnum.PENDING.getCode(),
                        GiftStatusEnum.PARTIAL_RECEIVED.getCode());

        // 停止领取（原子 CAS）：可撤回状态 → 已撤回。状态先翻转，
        // 领取接口按状态条件更新入账，翻转后任何并发领取均 0 行失败，
        // 保证撤回退库存与领取互斥（防止撤回与领取并发问题）
        boolean stopped = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, giftId)
                .in(ItemGift::getStatus, cancellableStatuses)
                .set(ItemGift::getStatus, GiftStatusEnum.CANCELLED.getCode())
                .set(ItemGift::getCancelTime, new Date())
                .set(ItemGift::getUpdateTime, new Date()));
        if (!stopped) {
            throw new AppException(ExceptionEnum.GIFT_STATUS_NOT_ALLOWED);
        }

        // 重读最新领取量（停止领取前已提交的领取需计入），退回剩余未领取库存
        ItemGift latest = this.getById(giftId);
        returnRemainingStock(latest);

        // 消息通知（S8）：撤回通知接收人（仅指定赠送有明确接收人；公开单不通知；无跳转路由进消息中心）
        if (GiftTypeEnum.DIRECT.getCode() == latest.getGiftType()
                && StrUtil.isNotBlank(latest.getReceiverUserId())) {
            publishAppMessageEvent(new AppMessageEvent()
                    .setUserId(latest.getReceiverUserId())
                    .setMsgType(MessageConstants.MSG_TYPE_GIFT)
                    .setTitle("赠送已取消")
                    .setContent(String.format("%s 取消了向你赠送的《%s》。",
                            getDisplayNickname(appUserService.getById(userId)),
                            getItemDisplayName(latest.getItemId())))
                    .setBizType(MessageConstants.BIZ_TYPE_GIFT_CANCEL)
                    .setBizId(latest.getId()));
        }

        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> revokeReceived(String giftId, String userId) {
        ItemGift itemGift = this.getById(giftId);
        if (ObjectUtil.isEmpty(itemGift)) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }
        if (!userId.equals(itemGift.getSenderUserId())) {
            throw new AppException(ExceptionEnum.GIFT_NOT_BELONG_TO_USER);
        }
        // 惰性过期翻转（未领取部分先按既有口径处理：过期部分已退库存）
        expireIfNeeded(itemGift);
        // 口径：仅已领完(2)走本接口全额追回；部分领取(1)的撤回统一走 cancelGift
        //（撤回剩余未领取部分、已领保留，先翻转状态停止领取防并发）
        if (GiftStatusEnum.FULL_RECEIVED.getCode() != itemGift.getStatus()) {
            throw new AppException(ExceptionEnum.GIFT_STATUS_NOT_ALLOWED);
        }
        // 并发防护：条件更新翻转终态抢占处理权（防与领取/响应/二次撤回竞态）
        boolean locked = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, giftId)
                .eq(ItemGift::getStatus, GiftStatusEnum.FULL_RECEIVED.getCode())
                .set(ItemGift::getStatus, GiftStatusEnum.CANCELLED.getCode())
                .set(ItemGift::getCancelTime, new Date())
                .set(ItemGift::getUpdateTime, new Date()));
        if (!locked) {
            throw new AppException(ExceptionEnum.GIFT_STATUS_NOT_ALLOWED);
        }

        int revokeTotal = ObjectUtil.isEmpty(itemGift.getReceivedQuantity())
                ? 0 : itemGift.getReceivedQuantity();

        // 1) 扣减各接收方实例（每批领取记录逐条扣减，扣到 0 → 销毁态）
        List<ItemGiftReceive> receives = itemGiftReceiveMapper.selectList(
                new LambdaQueryWrapper<ItemGiftReceive>().eq(ItemGiftReceive::getGiftId, giftId));
        for (ItemGiftReceive receive : receives) {
            deductReceiverInstance(receive, itemGift);
        }

        // 2) 赠出方合并（口径：物品撤回则合并；三级目标：原实例 → 同源 ori 实例 → 新建）
        String mergedItemId = mergeBackToSender(itemGift, userId, revokeTotal);

        itemGift.setReceivedQuantity(0);
        itemGift.setStatus(GiftStatusEnum.CANCELLED.getCode());
        itemGift.setCancelTime(new Date());
        itemGift.setUpdateTime(new Date());
        this.updateById(itemGift);

        // 3) 账本：custody 回归赠出方（单事件记总量；接收方侧逐批已分别记账）
        lineageService.append(new org.jeecg.modules.app.entity.ItemLineage()
                .setLocalId(itemGift.getLocalId())
                .setItemId(mergedItemId)
                .setEventType(MipEventType.GIFT_REVOKE.getCode())
                .setToUid(LineageService.hashUid(userId))
                .setOperator(LineageService.OPERATOR_USER)
                .setQty(revokeTotal)
                .setIdempotencyKey("gift_revoke_in:" + itemGift.getId()));

        Map<String, Object> data = new HashMap<>();
        data.put("giftId", giftId);
        data.put("revokeTotal", revokeTotal);
        data.put("mergedItemId", mergedItemId);
        return data;
    }

    /**
     * 撤回扣减单个接收方实例：按领取记录扣数量（0 → 销毁态），库存/档案同步并记接收方侧账本
     */
    private void deductReceiverInstance(ItemGiftReceive receive, ItemGift itemGift) {
        String targetItemId = StrUtil.isNotBlank(receive.getItemId())
                ? receive.getItemId()
                : resolveLegacyReceiveItemId(receive, itemGift);
        if (StrUtil.isBlank(targetItemId)) {
            return;
        }
        ItemSync receiverSync = itemSyncService.getItemSyncByItemIdAndUserId(targetItemId, receive.getUserId());
        if (ObjectUtil.isEmpty(receiverSync)) {
            // 接收方实例已不存在（丢弃/彻底删除）：无需扣减
            return;
        }
        int qty = Math.min(receive.getQuantity(), receiverSync.getQuantity());
        int remain = receiverSync.getQuantity() - qty;
        receiverSync.setQuantity(remain);
        if (remain <= 0) {
            receiverSync.setStatus(SyncStatusEnum.DESTROYED.getCode());
        }
        receiverSync.setUpdateTime(new Date());
        itemSyncService.updateById(receiverSync);
        ItemUserInventory inv = itemUserInventoryService.queryUserItem(receive.getUserId(), targetItemId);
        if (ObjectUtil.isNotEmpty(inv)) {
            inv.setQuantity(remain);
            itemUserInventoryService.updateItemById(inv);
        }
        syncInfoQuantity(targetItemId, remain);
        // 接收方侧账本（幂等键=领取记录）
        lineageService.append(new org.jeecg.modules.app.entity.ItemLineage()
                .setLocalId(itemGift.getLocalId())
                .setItemId(targetItemId)
                .setEventType(MipEventType.GIFT_REVOKE.getCode())
                .setFromUid(LineageService.hashUid(receive.getUserId()))
                .setToUid(LineageService.hashUid(itemGift.getSenderUserId()))
                .setOperator(LineageService.OPERATOR_USER)
                .setQty(qty)
                .setIdempotencyKey("gift_revoke_out:" + receive.getId()));
    }

    /**
     * 旧领取记录兼容（item_id 列上线前）：按赠送单 localId+user 定位旧口径实例
     */
    private String resolveLegacyReceiveItemId(ItemGiftReceive receive, ItemGift itemGift) {
        if (StrUtil.isBlank(itemGift.getLocalId())) {
            return null;
        }
        ItemSync legacy = itemSyncService.getItemSyncByLocalIdAndUserId(itemGift.getLocalId(), receive.getUserId());
        return legacy == null ? null : legacy.getItemId();
    }

    /**
     * 赠出方合并（撤回口径）：优先回归赠出方原实例（quantity 加回，销毁态复活）；
     * 原实例已不在（丢弃/彻底删除）→ 按新增处理（复制原档案新建独立实例）
     *
     * @return 合并/新增目标实例 itemId
     */
    private String mergeBackToSender(ItemGift itemGift, String senderUserId, int total) {
        ItemSync senderSync = itemSyncService.getItemSyncByItemIdAndUserId(itemGift.getItemId(), senderUserId);
        if (ObjectUtil.isNotEmpty(senderSync)) {
            int newQty = senderSync.getQuantity() + total;
            senderSync.setQuantity(newQty);
            if (senderSync.getStatus() != null
                    && SyncStatusEnum.DESTROYED.getCode() == senderSync.getStatus()) {
                senderSync.setStatus(SyncStatusEnum.SUCCESS.getCode());
            }
            senderSync.setUpdateTime(new Date());
            itemSyncService.updateById(senderSync);
            // 库存同步回补（create 扣的是 inventory，撤回合并需一并恢复）
            ItemUserInventory senderInv =
                    itemUserInventoryService.queryUserItem(senderUserId, senderSync.getItemId());
            if (ObjectUtil.isNotEmpty(senderInv)) {
                senderInv.setQuantity(senderInv.getQuantity() + total);
                itemUserInventoryService.updateItemById(senderInv);
            }
            syncInfoQuantity(senderSync.getItemId(), newQty);
            // 同步 v2 镜像（M1-15）：撤回合并回赠出方（含销毁行复活）→ state 存活行
            syncStateWriter.putFromV1(senderSync.getItemId(), senderUserId,
                    org.jeecg.modules.app.sync.core.service.SyncStateWriter.toJsonPayload(senderSync));
            return senderSync.getItemId();
        }
        // ③ 原实例不在：按新增处理（复制原档案新建实例）
        ItemInfo originInfo = itemInfoService.getById(itemGift.getItemId());
        ItemInfo newInfo = new ItemInfo();
        if (ObjectUtil.isNotEmpty(originInfo)) {
            BeanUtil.copyProperties(originInfo, newInfo);
            newInfo.setId(null);
        }
        newInfo.setUserId(senderUserId);
        newInfo.setQuantity(total);
        newInfo.setCreateTime(new Date());
        newInfo.setUpdateTime(new Date());
        itemInfoService.save(newInfo);
        String heldItemId = String.valueOf(newInfo.getId());
        ItemUserInventory inv = new ItemUserInventory();
        inv.setItemId(heldItemId);
        inv.setUserId(senderUserId);
        inv.setQuantity(total);
        inv.setStatus(0);
        inv.setIsDrop(0);
        inv.setIsSync(0);
        inv.setCreateTime(new Date());
        inv.setGetTime(new Date());
        itemUserInventoryService.save(inv);
        ItemSync newSync = new ItemSync();
        ItemSync originRow = itemSyncService.getItemSyncByItemId(itemGift.getItemId());
        if (ObjectUtil.isNotEmpty(originRow)) {
            BeanUtil.copyProperties(originRow, newSync);
            newSync.setId(null);
        }
        if (ObjectUtil.isNotEmpty(originInfo)) {
            // 原行不在（彻底删除）时从原档案补齐非空字段；
            // categoryId 无原始来源，以档案分类名回填兜底
            newSync.setCategoryId(originInfo.getCategory());
            newSync.setName(originInfo.getName());
            newSync.setIcon(originInfo.getIcon());
            newSync.setLevel(originInfo.getLevel());
            newSync.setDescription(originInfo.getDescription());
        }
        newSync.setItemId(heldItemId);
        newSync.setUserId(senderUserId);
        newSync.setLocalId(itemGift.getLocalId());
        newSync.setQuantity(total);
        newSync.setSyncStatus(SyncStatusEnum.UNSYNCED.getCode());
        newSync.setStatus(SyncStatusEnum.SUCCESS.getCode());
        newSync.setInventoryId(inv.getId());
        newSync.setVersion(1);
        newSync.setCreateTime(new Date());
        newSync.setUpdateTime(new Date());
        itemSyncService.save(newSync);
        // 同步 v2 镜像（M1-15）：撤回新增实例 → state 存活行
        syncStateWriter.putFromV1(heldItemId, senderUserId,
                org.jeecg.modules.app.sync.core.service.SyncStateWriter.toJsonPayload(newSync));
        return heldItemId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> respondGift(String giftId, String action, String userId) {
        // 免确认改造：仅保留拒绝——指定赠送创建即待领取，领取直接走 receive 接口
        if (!"reject".equals(action)) {
            if ("accept".equals(action)) {
                throw new AppException(ExceptionEnum.GIFT_RESPOND_ACCEPT_NOT_SUPPORTED);
            }
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
        ItemGift itemGift = this.getById(giftId);
        if (ObjectUtil.isEmpty(itemGift)) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }
        // 仅接收方本人可响应
        if (!userId.equals(itemGift.getReceiverUserId())) {
            throw new AppException(ExceptionEnum.GIFT_NOT_BELONG_TO_USER);
        }
        if (itemGift.getGiftType() == null || GiftTypeEnum.DIRECT.getCode() != itemGift.getGiftType()) {
            // 拒绝仅指定赠送存在（公开单无拒绝概念）
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }

        // 惰性过期翻转（到期未领取 → EXPIRED + 退回标记，拒绝随报错终止）
        expireIfNeeded(itemGift);

        // 并发防护：条件更新抢占处理权（领取 vs 撤回 vs 过期 vs 拒绝 竞态）
        // 仅未被领取过（status=0）可拒：整单退回托管——置 6 + returnStatus=1
        //（托管剩余物保持托管，进赠送人收件箱待收回，不直接回资产，由 claim-return 显式闭环）；
        // 条件更新失败即状态已被其他事务变更（已领取/已撤回/已过期均不可拒）
        boolean rejected = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, giftId)
                .eq(ItemGift::getStatus, GiftStatusEnum.PENDING.getCode())
                .set(ItemGift::getStatus, GiftStatusEnum.REJECTED.getCode())
                .set(ItemGift::getReturnStatus, 1)
                .set(ItemGift::getUpdateTime, new Date()));
        if (!rejected) {
            throw new AppException(ExceptionEnum.GIFT_REJECT_NOT_ALLOWED);
        }

        // 消息通知（S8）：拒绝通知赠送人（托管物进赠送人收件箱待收回）
        publishAppMessageEvent(new AppMessageEvent()
                .setUserId(itemGift.getSenderUserId())
                .setMsgType(MessageConstants.MSG_TYPE_GIFT)
                .setTitle("赠送被拒绝")
                .setContent(String.format("%s 拒绝了你的赠送《%s》。",
                        getDisplayNickname(appUserService.getById(userId)),
                        getItemDisplayName(itemGift.getItemId())))
                .setBizType(MessageConstants.BIZ_TYPE_GIFT_RESPOND)
                .setBizId(itemGift.getId())
                .setJumpRoute("giftDetail:" + itemGift.getId()));

        Map<String, Object> data = new HashMap<>();
        data.put("giftId", giftId);
        data.put("status", GiftStatusEnum.REJECTED.getCode());
        data.put("returnStatus", 1);
        return data;
    }

    @Override
    public List<Map<String, Object>> batchRespond(List<String> giftIds, String action, String userId) {
        if (CollectionUtil.isEmpty(giftIds)) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
        if (giftIds.size() > BATCH_RESPOND_LIMIT) {
            throw new AppException(ExceptionEnum.GIFT_RECEIVE_LIMIT_EXCEEDED);
        }
        // 免确认改造：批量响应仅支持拒绝（accept 已随确认制下线）
        if (!"reject".equals(action)) {
            if ("accept".equals(action)) {
                throw new AppException(ExceptionEnum.GIFT_RESPOND_ACCEPT_NOT_SUPPORTED);
            }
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
                item.put("status", data.getOrDefault("status", GiftStatusEnum.REJECTED.getCode()));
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
                || (GiftStatusEnum.PENDING.getCode() != gift.getStatus()
                        && GiftStatusEnum.PARTIAL_RECEIVED.getCode() != gift.getStatus())
                || gift.getValidEndTime() == null) {
            return false;
        }
        Date now = new Date();
        if (!now.after(gift.getValidEndTime())) {
            return false;
        }
        // 条件更新翻转：并发下仅一个事务翻转成功（避免重复标记退回）。
        // 0/1 态必有剩余托管：置 4 同时标记 returnStatus=1（退回赠送人收件箱待收回），
        // 托管物保持托管不直接回资产，由赠送人 claim-return 显式闭环
        return this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, gift.getId())
                .in(ItemGift::getStatus, GiftStatusEnum.PENDING.getCode(),
                        GiftStatusEnum.PARTIAL_RECEIVED.getCode())
                .set(ItemGift::getStatus, GiftStatusEnum.EXPIRED.getCode())
                .set(ItemGift::getReturnStatus, 1)
                .set(ItemGift::getUpdateTime, now));
    }

    @Override
    public boolean hasDirectGiftLock(String itemId) {
        if (ObjectUtil.isEmpty(itemId)) {
            return false;
        }
        Long count = this.lambdaQuery()
                .eq(ItemGift::getItemId, itemId)
                .eq(ItemGift::getGiftType, GiftTypeEnum.DIRECT.getCode())
                .eq(ItemGift::getStatus, GiftStatusEnum.PENDING.getCode())
                .count();
        return count != null && count > 0;
    }

    @Override
    public long countPendingReceive(String receiverUserId) {
        Long count = this.lambdaQuery()
                .eq(ItemGift::getReceiverUserId, receiverUserId)
                .eq(ItemGift::getGiftType, GiftTypeEnum.DIRECT.getCode())
                .eq(ItemGift::getStatus, GiftStatusEnum.PENDING.getCode())
                .count();
        return count == null ? 0 : count;
    }

    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void markGiftFailed(String giftId) {
        // 条件更新抢占：仅待领取可置失败（并发下已被领取/拒绝/过期翻转则 0 行 → 外层报状态错误）
        boolean marked = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, giftId)
                .eq(ItemGift::getStatus, GiftStatusEnum.PENDING.getCode())
                .set(ItemGift::getStatus, GiftStatusEnum.GIFT_FAILED.getCode())
                // 整单托管退回：托管剩余物进赠送人收件箱待收回，由 claim-return 显式闭环
                .set(ItemGift::getReturnStatus, 1)
                .set(ItemGift::getUpdateTime, new Date()));
        if (!marked) {
            throw new AppException(ExceptionEnum.GIFT_STATUS_NOT_ALLOWED);
        }
    }

    @Override
    public int expireOverdueGifts() {
        Date now = new Date();
        List<ItemGift> overdueGifts = this.lambdaQuery()
                .in(ItemGift::getStatus, GiftStatusEnum.PENDING.getCode(),
                        GiftStatusEnum.PARTIAL_RECEIVED.getCode())
                .lt(ItemGift::getValidEndTime, now)
                .list();
        int count = 0;
        for (ItemGift gift : overdueGifts) {
            // 逐条条件更新翻转：与领取懒校验/撤回/拒绝并发安全，仅一个事务翻转成功
            if (expireIfNeeded(gift)) {
                count++;
            }
        }
        return count;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> claimReturn(String giftId, String userId) {
        ItemGift itemGift = this.getById(giftId);
        if (ObjectUtil.isEmpty(itemGift)) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }
        // 仅赠送人本人可收回退回物
        if (!userId.equals(itemGift.getSenderUserId())) {
            throw new AppException(ExceptionEnum.GIFT_RETURN_NOT_ALLOWED);
        }
        Integer returnStatus = itemGift.getReturnStatus();
        if (returnStatus == null || returnStatus != 1) {
            if (returnStatus != null && returnStatus == 2) {
                // 幂等：已收回（2）重复调用直接返回成功，不重复入库
                return buildClaimReturnData(itemGift);
            }
            throw new AppException(ExceptionEnum.GIFT_RETURN_NOT_ALLOWED);
        }
        // 条件更新抢占：returnStatus 1→2（防并发重复入库），成功者执行托管物转回
        boolean claimed = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ItemGift>()
                .eq(ItemGift::getId, giftId)
                .eq(ItemGift::getReturnStatus, 1)
                .set(ItemGift::getReturnStatus, 2)
                .set(ItemGift::getUpdateTime, new Date()));
        if (!claimed) {
            // 并发下另一请求已完成收回：幂等返回成功
            return buildClaimReturnData(this.getById(giftId));
        }
        // 托管剩余物转回赠送人资产（复用退回入库逻辑：库存/sync/档案数量回补）
        returnRemainingStock(itemGift);

        // 消息通知（S8）：收回成功通知赠送人本人（消息中心留痕）
        publishAppMessageEvent(new AppMessageEvent()
                .setUserId(userId)
                .setMsgType(MessageConstants.MSG_TYPE_GIFT)
                .setTitle("托管物已收回")
                .setContent(String.format("你已将《%s》收回自己的资产，可在库存中查看。",
                        getItemDisplayName(itemGift.getItemId())))
                .setBizType(MessageConstants.BIZ_TYPE_GIFT_CLAIM_RETURN)
                .setBizId(itemGift.getId())
                .setJumpRoute("giftDetail:" + itemGift.getId()));

        return buildClaimReturnData(itemGift);
    }

    /**
     * claim-return 响应组装：与 receive 响应结构对齐（shipRecordId/shipDepositNo 恒为 null，
     * 退回不走发运单），附加入库物品信息（itemId/quantity/itemInfo）供端上重建本地物品
     */
    private Map<String, Object> buildClaimReturnData(ItemGift itemGift) {
        Map<String, Object> data = new HashMap<>();
        data.put("giftId", itemGift.getId());
        data.put("returnStatus", 2);
        data.put("shipRecordId", null);
        data.put("shipDepositNo", null);
        // 入库实例：退回合并回赠送人原实例（itemId 即赠送单原物品）
        data.put("itemId", itemGift.getItemId());
        ItemSync senderSync = itemSyncService.getItemSyncByItemIdAndUserId(
                itemGift.getItemId(), itemGift.getSenderUserId());
        data.put("quantity", senderSync == null ? null : senderSync.getQuantity());
        data.put("itemInfo", itemInfoService.getById(itemGift.getItemId()));
        return data;
    }

    @Override
    public Map<String, Object> queryReceiverProfile(String receiverUserId) {
        AppUser receiver = appUserService.getById(receiverUserId);
        if (ObjectUtil.isEmpty(receiver)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        Map<String, Object> data = new HashMap<>();
        data.put("userId", receiver.getId());
        // 用户名（账号名）：App 端用户信息页以 @用户名 展示，空值端上回退 userId
        data.put("username", receiver.getUsername());
        data.put("nickname", getDisplayNickname(receiver));
        data.put("avatar", receiver.getAvatar());
        data.put("intro", receiver.getIntro());
        // 开关状态（tbl_user_config）：关闭时 App 端提前置灰并提示，服务端 createGift 二次校验兜底
        UserConfig receiverConfig = iUserConfigService.queryConfigByUserId(receiverUserId);
        Integer receiveEnabled = (receiverConfig == null || receiverConfig.getGiftReceiveEnabled() == null)
                ? 1 : receiverConfig.getGiftReceiveEnabled();
        data.put("giftReceiveEnabled", receiveEnabled);
        return data;
    }

    /** 退回剩余托管库存并恢复同步状态（撤回/拒绝/过期翻转共用） */
    /**
     * 同步物品档案（tbl_item_info）数量：库存扣减/恢复/累加时保持 info 与 inventory/sync
     * 三表数量一致（D-3 修复：App 详情/列表读 info，缺失同步会显示旧数量）
     */
    private void syncInfoQuantity(String itemId, int newQuantity) {
        ItemInfo info = itemInfoService.getById(itemId);
        if (ObjectUtil.isEmpty(info)) {
            return;
        }
        info.setQuantity(Math.max(newQuantity, 0));
        info.setUpdateTime(new Date());
        itemInfoService.updateById(info);
    }

    /** 实物判定（等价口径）：需真实仓落仓的物品视为实物——物品当前落于真实站点仓/自建真实仓；虚拟仓为虚拟物品 */
    private boolean isPhysicalItem(ItemInfo itemInfo) {
        return itemInfo != null && itemInfo.getStationType() != null
                && (StationConstant.STATION_TYPE_REAL == itemInfo.getStationType()
                        || StationConstant.STATION_TYPE_STORAGE == itemInfo.getStationType());
    }

    /**
     * 受赠人默认实物仓判定：主站点绑定（is_default=1 且已绑定）或默认自建真实仓（isDefault=1）任一存在
     */
    private boolean hasDefaultRealStorage(String userId) {
        Long bindCount = userStationBindService.count(new LambdaQueryWrapper<UserStationBind>()
                .eq(UserStationBind::getUserId, userId)
                .eq(UserStationBind::getIsDefault, StationConstant.IS_DEFAULT_YES)
                .eq(UserStationBind::getStatus, StationConstant.BIND_STATUS_BOUND));
        if (bindCount != null && bindCount > 0) {
            return true;
        }
        Long storageCount = userStorageService.count(new LambdaQueryWrapper<UserStorage>()
                .eq(UserStorage::getUserId, userId)
                .eq(UserStorage::getIsDefault, StationConstant.IS_DEFAULT_YES));
        return storageCount != null && storageCount > 0;
    }

    /**
     * 领取落仓（指定单整单入库口径）：优先默认主站点真实仓，其次默认自建真实仓，否则虚拟仓
     * （沿用建档落仓逻辑 ItemInfoServiceImpl#fillDefaultStation 的「优先主站点」次序）
     */
    private void fillReceiverDefaultStation(ItemInfo receiveInfo, String receiverUserId) {
        UserStationBind defaultBind = userStationBindService.getOne(new LambdaQueryWrapper<UserStationBind>()
                .eq(UserStationBind::getUserId, receiverUserId)
                .eq(UserStationBind::getIsDefault, StationConstant.IS_DEFAULT_YES)
                .eq(UserStationBind::getStatus, StationConstant.BIND_STATUS_BOUND)
                .last("limit 1"), false);
        if (defaultBind != null) {
            receiveInfo.setStationId(defaultBind.getStationId());
            receiveInfo.setStationType(StationConstant.STATION_TYPE_REAL);
            return;
        }
        UserStorage defaultStorage = userStorageService.getOne(new LambdaQueryWrapper<UserStorage>()
                .eq(UserStorage::getUserId, receiverUserId)
                .eq(UserStorage::getIsDefault, StationConstant.IS_DEFAULT_YES)
                .last("limit 1"), false);
        if (defaultStorage != null) {
            receiveInfo.setStationId(defaultStorage.getId());
            receiveInfo.setStationType(StationConstant.STATION_TYPE_STORAGE);
            return;
        }
        // 无真实仓时落入虚拟仓（不存在则自动初始化）
        UserVirtualStation virtual = userVirtualStationService.ensureUserVirtualStation(receiverUserId);
        receiveInfo.setStationId(virtual.getId());
        receiveInfo.setStationType(StationConstant.STATION_TYPE_VIRTUAL);
    }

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

            // 恢复赠出方本人的 sync 行：新口径按 itemId+userId 精确定位（create 扣的就是该实例行；
            // localId+userId 在同 localId 多行时会 limit 1 取错行）
            ItemSync itemSync = itemSyncService.getItemSyncByItemIdAndUserId(itemGift.getItemId(), senderUserId);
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

            // 恢复赠出方物品档案数量（D-3）：与 inventory 恢复后的数量保持一致
            syncInfoQuantity(itemGift.getItemId(), inventory.getQuantity());
        }
    }

    @Override
    public Page<ItemGiftListVO> queryGiftList(Page<ItemGift> page, String userId, Integer type) {
        return queryGiftList(page, userId, type, null, null);
    }

    @Override
    public Page<ItemGiftListVO> queryGiftList(Page<ItemGift> page, String userId, Integer type, Integer status) {
        return queryGiftList(page, userId, type, status, null);
    }

    @Override
    public Page<ItemGiftListVO> queryGiftList(Page<ItemGift> page, String userId, Integer type, Integer status,
                                              Integer returnStatus) {
        LambdaQueryWrapper<ItemGift> queryWrapper = new LambdaQueryWrapper<>();

        // 收件箱待领取聚合：定向赠送且指定状态（type=2&status=0，过滤掉公开领取记录）
        if (type != null && type == 2 && status != null) {
            queryWrapper.eq(ItemGift::getReceiverUserId, userId)
                    .eq(ItemGift::getGiftType, GiftTypeEnum.DIRECT.getCode())
                    .eq(ItemGift::getStatus, status);
            if (returnStatus != null) {
                queryWrapper.eq(ItemGift::getReturnStatus, returnStatus);
            }
            queryWrapper.orderByDesc(ItemGift::getCreateTime);
            Page<ItemGift> resultPage = this.page(page, queryWrapper);
            return buildGiftListVOPage(resultPage);
        }

        if (type != null && type == 1) {
            // 我送出的：配合 status/returnStatus 过滤可拉取退回待收回聚合
            //（如 type=1&status=6&returnStatus=1 被拒退回 / status=4 过期退回 / status=7 赠送失败退回）
            queryWrapper.eq(ItemGift::getSenderUserId, userId);
            if (status != null) {
                queryWrapper.eq(ItemGift::getStatus, status);
            }
            if (returnStatus != null) {
                queryWrapper.eq(ItemGift::getReturnStatus, returnStatus);
            }
        } else if (type != null && type == 2) {
            // 我收到的：定向赠送给我的 + 我领取过的赠送（领取明细反查，含公开赠送多人领取）；
            // returnStatus 需分别并入两个 OR 分支，避免 AND/OR 优先级歧义
            queryWrapper.and(w -> {
                w.eq(ItemGift::getReceiverUserId, userId)
                        .eq(ItemGift::getGiftType, GiftTypeEnum.DIRECT.getCode());
                if (returnStatus != null) {
                    w.eq(ItemGift::getReturnStatus, returnStatus);
                }
            });
            LambdaQueryWrapper<ItemGiftReceive> receiveWrapper = new LambdaQueryWrapper<>();
            receiveWrapper.eq(ItemGiftReceive::getUserId, userId);
            List<ItemGiftReceive> receiveList = itemGiftReceiveMapper.selectList(receiveWrapper);
            List<String> receivedGiftIds = receiveList.stream()
                    .map(ItemGiftReceive::getGiftId)
                    .filter(ObjectUtil::isNotEmpty)
                    .distinct()
                    .collect(Collectors.toList());
            if (CollectionUtil.isNotEmpty(receivedGiftIds)) {
                if (returnStatus != null) {
                    queryWrapper.or(w -> w.in(ItemGift::getId, receivedGiftIds)
                            .eq(ItemGift::getReturnStatus, returnStatus));
                } else {
                    queryWrapper.or(w -> w.in(ItemGift::getId, receivedGiftIds));
                }
            }
        } else if (returnStatus != null) {
            // 未指定类型：全量按退回子状态过滤
            queryWrapper.eq(ItemGift::getReturnStatus, returnStatus);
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

    /**
     * 发布消息事件（S8 消息挂点）：文案已在业务侧组装为最终内容，
     * 事务提交后由 AppMessageEventListener 异步落库+推送；发布异常不影响主业务
     */
    private void publishAppMessageEvent(AppMessageEvent event) {
        try {
            applicationEventPublisher.publishEvent(event);
        } catch (Exception e) {
            log.warn("[gift-message] 消息事件发布失败: bizType={} bizId={} userId={}",
                    event.getBizType(), event.getBizId(), event.getUserId(), e);
        }
    }

    /** 物品名查询兜底（消息文案用，物品被删/异常时占位） */
    private String getItemDisplayName(String itemId) {
        ItemInfo info = itemInfoService.getById(itemId);
        return ObjectUtil.isEmpty(info) || StrUtil.isBlank(info.getName()) ? "物品" : info.getName();
    }

    /** 多数量物品名展示：qty>1 时《物品名》×N */
    private String withQuantity(String itemName, int quantity) {
        return quantity > 1 ? itemName + "×" + quantity : itemName;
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

    /**
     * 同单多批领取定位：该用户对本赠送单的首批领取实例（tbl_item_gift_receive.item_id）。
     * 旧记录（item_id 列上线前）回退赠送单 localId+user 定位；首领返回 null
     */
    private ItemSync findPriorReceivedSync(String giftId, String userId) {
        ItemGiftReceive first = itemGiftReceiveMapper.selectOne(
                new LambdaQueryWrapper<ItemGiftReceive>()
                        .eq(ItemGiftReceive::getGiftId, giftId)
                        .eq(ItemGiftReceive::getUserId, userId)
                        .orderByAsc(ItemGiftReceive::getReceiveTime)
                        .last("limit 1"));
        if (ObjectUtil.isEmpty(first)) {
            return null;
        }
        if (StrUtil.isNotBlank(first.getItemId())) {
            return itemSyncService.getItemSyncByItemIdAndUserId(first.getItemId(), userId);
        }
        // 旧记录（item_id 为空）按新口径视为首领：新建独立实例，不再跨记录合并
        return null;
    }

    private void saveGiftReceiveRecord(String giftId, String userId, int quantity, String heldItemId) {
        ItemGiftReceive receiveRecord = new ItemGiftReceive();
        receiveRecord.setGiftId(giftId);
        receiveRecord.setItemId(heldItemId);
        receiveRecord.setUserId(userId);
        receiveRecord.setQuantity(quantity);
        receiveRecord.setReceiveTime(new Date());
        receiveRecord.setCreateTime(new Date());
        itemGiftReceiveMapper.insert(receiveRecord);
    }

}