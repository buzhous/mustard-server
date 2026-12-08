package org.jeecg.modules.app.service.impl;

import org.jeecg.modules.app.service.StatsEventService;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.boot.starter.lock.annotation.JLock;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.enums.RuinsAuditStatusEnum;
import org.jeecg.modules.app.bean.enums.RuinsStatusEnum;
import org.jeecg.modules.app.bean.enums.SyncStatusEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.bean.vo.queue.ItemSyncReqVO;
import org.jeecg.modules.app.bean.vo.ruins.ItemRuinsListVO;
import org.jeecg.modules.app.constant.LockConstant;
import org.jeecg.modules.app.entity.ItemRuins;
import org.jeecg.modules.app.entity.ItemSync;
import org.jeecg.modules.app.entity.ItemUserInventory;
import org.jeecg.modules.app.entity.UserCoupon;
import org.jeecg.modules.app.mapper.ItemRuinsMapper;
import org.jeecg.modules.app.mip.LineageService;
import org.jeecg.modules.app.mip.MipEventType;
import org.jeecg.modules.app.service.IItemRuinsService;
import org.jeecg.modules.app.service.IItemSyncService;
import org.jeecg.modules.app.service.IItemUserInventoryService;
import org.jeecg.modules.app.service.IUserCouponService;
import org.jeecg.modules.app.service.RuinsAuditService;
import org.jeecg.modules.app.utils.FieldElementUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;


@Slf4j
@Service
public class ItemRuinsServiceImpl extends ServiceImpl<ItemRuinsMapper, ItemRuins> implements IItemRuinsService {

    @Autowired
    IItemSyncService itemSyncService;

    @Autowired
    IUserCouponService userCouponService;

    @Autowired
    IItemUserInventoryService itemUserInventoryService;

    @Autowired
    LineageService lineageService;

    @Autowired
    StatsEventService statsEventService;

    @Autowired
    RuinsAuditService ruinsAuditService;

    @Override
    public IPage<ItemRuinsListVO> queryNotPickupRuinsPage(Integer page, Integer size, String userId) {
        // 查询分页列表
        QueryWrapper<ItemRuins> queryWrapper = new QueryWrapper<>();
        // 获取未拾取
        queryWrapper.lambda().eq(ItemRuins::getStatus, RuinsStatusEnum.NOT_PICKUP.getCode());
        // 仅审核通过（自动过审/人工过审）的记录对广场可见
        queryWrapper.lambda().in(ItemRuins::getAuditStatus, RuinsAuditStatusEnum.PASSED_CODES);
        // 管理员指定拾取者的记录（pickup_user 非空）仅对被指定用户可见
        queryWrapper.lambda().and(w -> w.isNull(ItemRuins::getPickupUser)
                .or().eq(ItemRuins::getPickupUser, "")
                .or().eq(ItemRuins::getPickupUser, userId));
        Page<ItemRuins> page1 = new Page<>(page, size);
        IPage<ItemRuins> ruinsPage = this.baseMapper.selectPage(page1, queryWrapper);
        // 转换分页数据到IPage<ItemRuinsListVO>（tags为JSON字符串，需通过FieldElementUtil解析为List）
        IPage<ItemRuinsListVO> iPageVO = new Page<>(ruinsPage.getCurrent(), ruinsPage.getSize(), ruinsPage.getTotal());
        List<ItemRuinsListVO> voList = ruinsPage.getRecords().stream()
                .map(r -> toRuinsVO(r, null))
                .collect(Collectors.toList());
        iPageVO.setRecords(voList);
        return iPageVO;
    }

    @Override
    public IPage<ItemRuinsListVO> nearbyRuinsPage(double latitude, double longitude, double radiusKm,
                                                  Integer page, Integer size, String userId) {
        // 与广场推荐同口径的可见范围，仅多限带定位记录（latitude IS NOT NULL）
        QueryWrapper<ItemRuins> queryWrapper = new QueryWrapper<>();
        queryWrapper.lambda().eq(ItemRuins::getStatus, RuinsStatusEnum.NOT_PICKUP.getCode());
        queryWrapper.lambda().in(ItemRuins::getAuditStatus, RuinsAuditStatusEnum.PASSED_CODES);
        queryWrapper.lambda().and(w -> w.isNull(ItemRuins::getPickupUser)
                .or().eq(ItemRuins::getPickupUser, "")
                .or().eq(ItemRuins::getPickupUser, userId));
        queryWrapper.lambda().isNotNull(ItemRuins::getLatitude).isNotNull(ItemRuins::getLongitude);
        // 广场记录量级小：内存 Haversine 过滤排序分页，无需空间索引
        List<ItemRuins> ruins = this.baseMapper.selectList(queryWrapper);
        double maxDistanceM = radiusKm * 1000.0;
        List<ItemRuinsListVO> matched = new java.util.ArrayList<>();
        for (ItemRuins r : ruins) {
            long distanceM = haversineM(latitude, longitude,
                    r.getLatitude().doubleValue(), r.getLongitude().doubleValue());
            if (distanceM <= maxDistanceM) {
                matched.add(toRuinsVO(r, distanceM));
            }
        }
        matched.sort(java.util.Comparator.comparingLong(ItemRuinsListVO::getDistanceM));

        IPage<ItemRuinsListVO> result = new Page<>(page, size, matched.size());
        int from = Math.min(Math.max(0, page - 1) * size, matched.size());
        int to = Math.min(from + size, matched.size());
        result.setRecords(new java.util.ArrayList<>(matched.subList(from, to)));
        return result;
    }

    /** 殷墟列表 VO 装配（tags 为 JSON 字符串，需通过 FieldElementUtil 解析为 List） */
    private ItemRuinsListVO toRuinsVO(ItemRuins r, Long distanceM) {
        ItemRuinsListVO vo = FieldElementUtil.convertObject(r, new ItemRuinsListVO());
        // 殷墟记录主键，app 拾取入参 ruinsId
        vo.setRuinsId(String.valueOf(r.getId()));
        // 实体字段为 categoryId，VO 为 category，名称不一致需手动映射
        vo.setCategory(r.getCategoryId());
        vo.setDistanceM(distanceM);
        vo.setLatitude(r.getLatitude());
        vo.setLongitude(r.getLongitude());
        return vo;
    }

    /** Haversine 球面距离（米） */
    private long haversineM(double lat1, double lon1, double lat2, double lon2) {
        double rad = Math.PI / 180.0;
        double dLat = (lat2 - lat1) * rad;
        double dLon = (lon2 - lon1) * rad;
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return Math.round(6371000.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a)));
    }

    @Override
    public ItemRuins queryRuinByItemId(String itemId, String localId) {
        QueryWrapper<ItemRuins> queryWrapper = new QueryWrapper<>();
        queryWrapper.lambda().eq(ItemRuins::getItemId, itemId);
        queryWrapper.lambda().eq(ItemRuins::getLocalId, localId);
        queryWrapper.last("limit 1");
        return this.getOne(queryWrapper);
    }

    @Override
    public ItemRuins queryRuinByRuinsId(String ruinsId, String itemId) {
        QueryWrapper<ItemRuins> queryWrapper = new QueryWrapper<>();
        queryWrapper.lambda().eq(ItemRuins::getItemId, itemId);
        queryWrapper.lambda().eq(ItemRuins::getId, ruinsId);
        queryWrapper.last("limit 1");
        return this.getOne(queryWrapper);
    }

    @Override
    public boolean dropToRuins(ItemSync itemSync, java.math.BigDecimal latitude, java.math.BigDecimal longitude) {
        ItemRuins itemRuins = BeanUtil.copyProperties(itemSync, ItemRuins.class);
        // 丢入定位：App 销毁时上报（官方上架走独立链路），null=不参与「附近」检索
        itemRuins.setLatitude(latitude);
        itemRuins.setLongitude(longitude);
        ItemRuins ruinExist = queryRuinByItemId(itemRuins.getItemId(), itemRuins.getLocalId());
        if (ruinExist == null) {
            itemRuins.setStatus(RuinsStatusEnum.NOT_PICKUP.getCode());
            // 丢弃成功先入审核池(audit_status=0)：Redis 队列异步自动审核，通过前广场不可见
            markPendingAudit(itemRuins);
            boolean saved = this.saveOrUpdate(itemRuins);
            if (saved) {
                ruinsAuditService.enqueueAudit(itemRuins.getId());
            }
            return saved;
        } else {
            boolean wasPicked = ruinExist.getStatus() != null
                    && ruinExist.getStatus() == RuinsStatusEnum.PICKUP.getCode();
            // 同一物品多次销毁丢入殷墟：未拾取记录累加库存数量；
            // 已拾取记录被重新丢弃：以本次丢弃数量重新投池（原拾取历史清零）
            if (!wasPicked && itemRuins.getQuantity() != null) {
                int existQuantity = ruinExist.getQuantity() == null ? 0 : ruinExist.getQuantity();
                itemRuins.setQuantity(existQuantity + itemRuins.getQuantity());
            }
            // 关键修复：更新必须锁定到已存在记录——BeanUtil 拷贝来的 id 是本次 sync 行 id，
            // 拾取会重建 sync 行（新 id），按新 id 更新必然 0 行 → 返回 false →
            // 物品已销毁却未入池（凭空消失），客户端重试即报「已被销毁」
            itemRuins.setId(ruinExist.getId());
            itemRuins.setStatus(RuinsStatusEnum.NOT_PICKUP.getCode());
            // 重复丢弃内容可能变化：重置审核池并重新入队异步审核
            markPendingAudit(itemRuins);
            // 已拾取→重新投池：拾取人/拾取时间需显式置 NULL（updateById 跳过 null 字段清不掉）
            LambdaUpdateWrapper<ItemRuins> updateWrapper = new LambdaUpdateWrapper<ItemRuins>()
                    .eq(ItemRuins::getId, ruinExist.getId());
            if (wasPicked) {
                updateWrapper.set(ItemRuins::getPickupUser, null)
                        .set(ItemRuins::getPickupTime, null);
            }
            boolean updated = this.update(itemRuins, updateWrapper);
            if (updated) {
                ruinsAuditService.enqueueAudit(itemRuins.getId());
            }
            return updated;
        }
    }

    /**
     * 重置为审核池待审核状态（人工审核结论会被重新丢弃覆盖重审）
     */
    private void markPendingAudit(ItemRuins itemRuins) {
        itemRuins.setAuditStatus(RuinsAuditStatusEnum.NOT_AUDITED.getCode());
        itemRuins.setAuditHitWords(null);
        itemRuins.setAuditTime(null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @JLock(lockKey = "'" + LockConstant.ITEM_PICKUP_LOCK + "' + #runsId")
    public ItemSync pickup(String runsId, String itemId, String userId) {
        ItemRuins ruins = queryRuinByRuinsId(runsId, itemId);
        if (ruins == null) {
            throw new AppException(ExceptionEnum.ITEM_NOT_EXIST);
        }
        // 仅审核通过（自动过审/人工过审）的记录可被拾取
        if (!RuinsAuditStatusEnum.isPassed(ruins.getAuditStatus())) {
            throw new AppException(ExceptionEnum.RUINS_NOT_AUDITED);
        }

        // a) 原子锁定一张可用殷墟拾取券（FOR UPDATE 行锁，事务内生效）
        UserCoupon userCoupon = userCouponService.lockAvailableRuinsPickupCoupon(userId);
        if (userCoupon == null) {
            throw new AppException(ExceptionEnum.RUINS_PICKUP_COUPON_NOT_ENOUGH);
        }

        // b) 原子翻转殷墟行：仅未拾取可更新，影响行数为0表示已被别人抢走，事务回滚券不扣
        int rows = this.baseMapper.pickupRuins(ruins.getId(), userId, DateUtil.date());
        if (rows == 0) {
            throw new AppException(ExceptionEnum.RUINS_ALREADY_PICKED);
        }

        // c) 物品同步进拾取者名下（localId保持，userId换成拾取者，数量取殷墟记录）
        ItemSyncReqVO syncVO = FieldElementUtil.convertObject(ruins, new ItemSyncReqVO());
        syncVO.setUserId(userId);
        syncVO.setLocalId(ruins.getLocalId());
        syncVO.setQuantity(ruins.getQuantity());
        ItemSync itemSync = itemSyncService.syncFromRuins(syncVO);
        // 更新殷墟记录关联新itemId
        this.baseMapper.updateRuinsItemId(ruins.getId(), itemSync.getItemId());

        // MIP 流转账本：殷墟拾取（custody 交接，幂等键=殷墟记录，重试零重复）
        lineageService.append(new org.jeecg.modules.app.entity.ItemLineage()
                .setLocalId(ruins.getLocalId())
                .setItemId(itemSync.getItemId())
                .setEventType(MipEventType.RUINS_PICK.getCode())
                .setFromUid(LineageService.hashUid(ruins.getUserId()))
                .setToUid(LineageService.hashUid(userId))
                .setOperator(LineageService.OPERATOR_USER)
                .setQty(ruins.getQuantity())
                .setIdempotencyKey("ruins_pick:" + ruins.getId()));

        // F1 运营统计：殷墟拾取成功
        statsEventService.fire("pickup_claimed", userId, null);

        // d) 标记券已使用
        userCouponService.useCoupon(userId, userCoupon.getId(), runsId);
        return itemSync;
    }

}