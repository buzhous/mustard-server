package org.jeecg.modules.app.service.impl;

import org.jeecg.modules.app.service.StatsEventService;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.enums.ItemStatusEnum;
import org.jeecg.modules.app.bean.enums.SyncStatusEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.bean.vo.item.ItemInfoCreateVO;
import org.jeecg.modules.app.bean.vo.item.ItemInfoQueryVO;
import org.jeecg.modules.app.bean.vo.fields.ElementAttributeVO;
import org.jeecg.modules.app.bean.vo.fields.FieldElementVO;
import org.jeecg.modules.app.constant.StationConstant;
import org.jeecg.modules.app.entity.ItemInfo;
import org.jeecg.modules.app.entity.warehouse.UserStationBind;
import org.jeecg.modules.app.entity.warehouse.UserStorage;
import org.jeecg.modules.app.entity.warehouse.UserVirtualStation;
import org.jeecg.modules.app.mapper.ItemInfoMapper;
import org.jeecg.modules.app.mip.LineageService;
import org.jeecg.modules.app.mip.MipComponentRegistry;
import org.jeecg.modules.app.mip.MipEventType;
import org.jeecg.modules.app.mip.MipWriteSupport;
import org.jeecg.modules.app.service.IItemInfoService;
import org.jeecg.modules.app.service.IUserStationBindService;
import org.jeecg.modules.app.service.IUserStorageService;
import org.jeecg.modules.app.service.IUserVirtualStationService;
import org.jeecg.modules.app.service.ItemSearchIndexService;
import org.jeecg.modules.app.utils.FieldElementUtil;
import org.jeecg.modules.app.utils.FieldRuleSnapshot;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;


@Service
public class ItemInfoServiceImpl extends ServiceImpl<ItemInfoMapper, ItemInfo> implements IItemInfoService {

    /** 物品名称最大长度（App 端输入框 maxLength 同步为 25） */
    private static final int ITEM_NAME_MAX_LENGTH = 25;

    /** 属性名称最大长度（App 端添加属性输入同步为 25） */
    private static final int ITEM_ATTR_NAME_MAX_LENGTH = 25;

    /** 价格上限（App 端价格输入同步为 0~999999999） */
    private static final BigDecimal ITEM_PRICE_MAX = new BigDecimal("999999999");

    /** 数量上限（App 端数量输入同步为 1~999999） */
    private static final int ITEM_QUANTITY_MAX = 999999;

    /** 未知组件文本值最大长度（App 端兜底行输入同步为 42；渲染行为非规则，留端内口径） */
    private static final int ITEM_UNKNOWN_TEXT_MAX_LENGTH = 42;

    private final IUserStationBindService userStationBindService;
    private final IUserVirtualStationService userVirtualStationService;
    private final IUserStorageService userStorageService;
    private final LineageService lineageService;
    private final ItemSearchIndexService searchIndexService;

    public ItemInfoServiceImpl(IUserStationBindService userStationBindService,
                               IUserVirtualStationService userVirtualStationService,
                               IUserStorageService userStorageService,
                               LineageService lineageService,
                               StatsEventService statsEventService,
                               ItemSearchIndexService searchIndexService) {
        this.userStationBindService = userStationBindService;
        this.userVirtualStationService = userVirtualStationService;
        this.userStorageService = userStorageService;
        this.lineageService = lineageService;
        this.statsEventService = statsEventService;
        this.searchIndexService = searchIndexService;
    }

    private StatsEventService statsEventService;

    /** 物品名称长度限制：新增/编辑/MIP identity 同步统一校验（超限抛业务异常） */
    private void validateItemName(String name) {
        if (name != null && name.length() > ITEM_NAME_MAX_LENGTH) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR,
                    "物品名称最多" + ITEM_NAME_MAX_LENGTH + "个字");
        }
    }

    /**
     * 物品内容限制校验：价格/数量/属性名/组件文本值，新增/编辑统一走此校验，
     * 限制经 FieldRuleSnapshot 读表（content_rule 为唯一数据源，超限抛业务异常）
     */
    private void validateItemContent(ItemInfoCreateVO createVO) {
        if (createVO.getPrice() != null
                && (createVO.getPrice().compareTo(BigDecimal.ZERO) < 0
                        || createVO.getPrice().compareTo(ITEM_PRICE_MAX) > 0)) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR,
                    "价格需在0~999999999之间");
        }
        if (createVO.getQuantity() != null) {
            // 下限 1 由 App 输入保证；服务端容忍 0（存量部分销毁/清空库存的同步场景），
            // 仅拒绝负数与超上限
            if (createVO.getQuantity() < 0 || createVO.getQuantity() > ITEM_QUANTITY_MAX) {
                throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR,
                        "数量需在0~" + ITEM_QUANTITY_MAX + "之间");
            }
        }
        if (createVO.getAttributes() != null) {
            for (ElementAttributeVO attribute : createVO.getAttributes()) {
                if (attribute != null && attribute.getName() != null
                        && attribute.getName().length() > ITEM_ATTR_NAME_MAX_LENGTH) {
                    throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR,
                            "属性名称最多" + ITEM_ATTR_NAME_MAX_LENGTH + "个字");
                }
            }
        }
        if (createVO.getFields() != null) {
            for (FieldElementVO field : createVO.getFields()) {
                if (field == null || field.getContent() == null || field.getElement() == null) {
                    continue;
                }
                String text = field.getContent().getText();
                if (text == null || text.isEmpty()) {
                    continue;
                }
                Integer max = fieldTextMaxLength(field.getElement());
                if (max != null && text.length() > max) {
                    throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR,
                            "字段内容最多" + max + "个字");
                }
            }
        }
    }

    /**
     * 组件文本值长度上限（规则驱动）：组件 text 槽位的规则 maxLength 即上限；
     * 无 text 槽位的规则组件不做文本长度限制；未知组件（规则快照外，注册表外兜底）文本 42
     */
    private Integer fieldTextMaxLength(int element) {
        FieldRuleSnapshot.SlotRule slot = FieldRuleSnapshot.slots(element).get("text");
        if (slot != null) {
            return slot.maxLength();
        }
        return MipComponentRegistry.isKnown(element)
                ? null
                : ITEM_UNKNOWN_TEXT_MAX_LENGTH;
    }

    /**
     * 建档来源映射：operator "agent"（AI 建档）→ ai；"agent:{appKey尾4位}"（开放平台 MCP）→ mcp；其余 manual
     */
    private String resolveSource(String operator) {
        if (operator == null || operator.isBlank()) {
            return "manual";
        }
        if ("agent".equals(operator)) {
            return "ai";
        }
        if (operator.startsWith(LineageService.OPERATOR_AGENT_PREFIX)) {
            return "mcp";
        }
        return "manual";
    }

    /**
     * 物品落仓：
     * 1) 客户端显式传 stationId 时校验归属后使用
     * 2) 未指定时自动落入默认仓位：优先用户主站点(is_default=1)真实仓，否则虚拟仓
     */
    private void fillDefaultStation(ItemInfoCreateVO createVO, ItemInfo item) {
        // 显式指定仓位：校验该仓位属于当前用户
        if (ObjectUtil.isNotEmpty(createVO.getStationId()) && createVO.getStationType() != null) {
            validateStationOwnership(createVO.getUserId(), createVO.getStationId(), createVO.getStationType());
            item.setStationId(createVO.getStationId());
            item.setStationType(createVO.getStationType());
            return;
        }
        // 默认落仓：优先主站点
        UserStationBind defaultBind = userStationBindService.getOne(new LambdaQueryWrapper<UserStationBind>()
                .eq(UserStationBind::getUserId, createVO.getUserId())
                .eq(UserStationBind::getIsDefault, StationConstant.IS_DEFAULT_YES)
                .eq(UserStationBind::getStatus, StationConstant.BIND_STATUS_BOUND)
                .last("limit 1"), false);
        if (defaultBind != null) {
            item.setStationId(defaultBind.getStationId());
            item.setStationType(StationConstant.STATION_TYPE_REAL);
            return;
        }
        // 无主站点时落入虚拟仓（不存在则自动初始化）
        UserVirtualStation virtual = userVirtualStationService.ensureUserVirtualStation(createVO.getUserId());
        item.setStationId(virtual.getId());
        item.setStationType(StationConstant.STATION_TYPE_VIRTUAL);
    }

    /**
     * 校验仓位归属：官方绑定仓须为本人已绑定站点，虚拟仓须为本人虚拟仓，自建真实仓须为本人未删除仓库
     */
    private void validateStationOwnership(String userId, String stationId, Integer stationType) {
        if (StationConstant.STATION_TYPE_REAL == stationType) {
            UserStationBind bind = userStationBindService.getOne(new LambdaQueryWrapper<UserStationBind>()
                    .eq(UserStationBind::getUserId, userId)
                    .eq(UserStationBind::getStationId, stationId)
                    .eq(UserStationBind::getStatus, StationConstant.BIND_STATUS_BOUND)
                    .last("limit 1"), false);
            if (ObjectUtil.isEmpty(bind)) {
                throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
            }
        } else if (StationConstant.STATION_TYPE_VIRTUAL == stationType) {
            UserVirtualStation virtual = userVirtualStationService.getById(stationId);
            if (ObjectUtil.isEmpty(virtual) || !userId.equals(virtual.getUserId())) {
                throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
            }
        } else if (StationConstant.STATION_TYPE_STORAGE == stationType) {
            UserStorage storage = userStorageService.getById(stationId);
            // @TableLogic 自动过滤已删除记录
            if (ObjectUtil.isEmpty(storage) || !userId.equals(storage.getUserId())) {
                throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
            }
        } else {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
    }

    @Override
    public ItemInfo queryItemInfo(String itemId) {
        return this.getById(itemId);
    }

    @Override
    public ItemInfo queryItemInfoByLocalId(String userId, String localId) {
        LambdaQueryWrapper<ItemInfo> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ItemInfo::getLocalId, localId);
        queryWrapper.eq(ItemInfo::getUserId, userId);
        queryWrapper.last("limit 1");
        return this.getOne(queryWrapper);
    }

    @Override
    public boolean createItemInfo(ItemInfoCreateVO createVO) {
        return this.createItemInfo(createVO, LineageService.OPERATOR_USER);
    }

    @Override
    public boolean createItemInfo(ItemInfoCreateVO createVO, String operator) {
        if (ObjectUtil.isEmpty(createVO.getUserId()) || ObjectUtil.isEmpty(createVO.getLocalId())) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
        validateItemName(createVO.getName());
        validateItemContent(createVO);
        ItemInfo itemInfo = this.queryItemInfoByLocalId(createVO.getUserId(), createVO.getLocalId());
        if (ObjectUtil.isNotEmpty(itemInfo)) {
            // TODO 存在修改本地恢复风险
            createVO.setItemId(String.valueOf(itemInfo.getId()));
            return true;
        }
        // 解析数据，生成物品（List<FieldElementVO> → JSON 字符串：BeanUtil 对 List→String 会落 toString 破坏 MIP 契约）
        ItemInfo item = FieldElementUtil.convertToJsonFields(createVO, new ItemInfo());
        // 调用方已指定 itemId 时以其为物品主键（客户端生成雪花 id，全链路 info/inventory/sync/state 一致）。
        // 缺失该映射会让建档后 getById(itemId) 查不到刚建的档案：库存静默不建、
        // v1 兼容行 inventory_id（NOT NULL 无默认值）报错，v2 put-new 全量失败（2026-12-10 线上事故）
        if (ObjectUtil.isEmpty(item.getId()) && ObjectUtil.isNotEmpty(createVO.getItemId())) {
            item.setId(Long.valueOf(createVO.getItemId()));
        }
        item.setCreateTime(DateUtil.date());
        item.setUpdateTime(DateUtil.date());
        // MIP 写路径补级：fields 落库前追加 sensitivity（服务端单点计算，幂等）
        item.setFields(MipWriteSupport.enrich(item.getFields()));
        // 物品落仓：未指定仓位时自动落入用户默认仓位（优先主站点，其次虚拟仓）
        this.fillDefaultStation(createVO, item);
        // 建档来源标记：operator→source 映射（agent→ai / agent:*→mcp / 其余 manual）
        item.setSource(resolveSource(operator));
        // 创建物品信息
        boolean result = this.saveOrUpdate(item);
        if (result) {
            // 检索索引快照 UPSERT（同事务，失败不阻断）
            searchIndexService.rebuild(item.getId());
            // MIP 流转账本：建档 mint（链首事件，幂等键含 itemId 防重复建档污染）
            lineageService.append(new org.jeecg.modules.app.entity.ItemLineage()
                    .setLocalId(createVO.getLocalId())
                    .setItemId(String.valueOf(item.getId()))
                    .setEventType(MipEventType.MINT.getCode())
                    .setToUid(LineageService.hashUid(createVO.getUserId()))
                    .setOperator(operator)
                    .setIdempotencyKey("mint:" + item.getId()));
            // F1 运营统计：首次建档（channel: ai/manual）
            statsEventService.fire("first_item_created", createVO.getUserId(),
                    new com.alibaba.fastjson.JSONObject().fluentPut("channel",
                            "agent".equalsIgnoreCase(operator) ? "ai" : "manual"));
        }
        createVO.setItemId(String.valueOf(item.getId()));
        return result;
    }

    @Override
    public boolean createItemInfoTmp(ItemInfoCreateVO itemInfoCreateVO) {
        // 创建线上物品
        itemInfoCreateVO.setLocalId(itemInfoCreateVO.getLocalId());
        itemInfoCreateVO.setUserId(itemInfoCreateVO.getUserId());
        itemInfoCreateVO.setStatus(ItemStatusEnum.TEMPORARY.getCode());
        itemInfoCreateVO.setCategory("0");
        return this.createItemInfo(itemInfoCreateVO);
    }

    @Override
    public boolean updateItemInfo(ItemInfoCreateVO createVO) {
        if (ObjectUtil.isEmpty(createVO.getUserId()) || ObjectUtil.isEmpty(createVO.getItemId())) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
        ItemInfo itemInfoExist = this.queryItemInfo(createVO.getItemId());
        if (ObjectUtil.isEmpty(itemInfoExist)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        // 内容限制校验：与 App 输入框同步（价格/数量/属性名/组件文本值）
        validateItemContent(createVO);
        // 解析数据，生成物品
        ItemInfo itemInfo = FieldElementUtil.convertToJsonFields(createVO, new ItemInfo());
        itemInfo.setId(itemInfoExist.getId());
        itemInfo.setCreateTime(DateUtil.date());
        itemInfo.setUpdateTime(DateUtil.date());
        // MIP 写路径补级：fields 追加 sensitivity，并按组件值为权威回写 identity 列（E-SYNC）
        itemInfo.setFields(MipWriteSupport.enrich(itemInfo.getFields()));
        MipWriteSupport.IdentitySync sync = MipWriteSupport.computeIdentitySync(itemInfo.getFields());
        if (sync.name() != null) {
            validateItemName(sync.name());
            itemInfo.setName(sync.name());
        }
        if (sync.icon() != null) {
            itemInfo.setIcon(sync.icon());
        }
        if (sync.category() != null) {
            itemInfo.setCategory(sync.category());
        }
        if (sync.level() != null) {
            itemInfo.setLevel(sync.level());
        }
        // 状态：客户端显式传入时透传，否则恢复为正常
        itemInfo.setStatus(ObjectUtil.defaultIfNull(createVO.getStatus(), ItemStatusEnum.NORMAL.getCode()));
        // 仓位字段成对更新：仅当 stationId 与 stationType 同时显式指定时才生效，避免半更新
        if (ObjectUtil.isEmpty(itemInfo.getStationId()) || itemInfo.getStationType() == null) {
            itemInfo.setStationId(null);
            itemInfo.setStationType(null);
        } else {
            validateStationOwnership(createVO.getUserId(), itemInfo.getStationId(), itemInfo.getStationType());
        }
        // 更新物品信息
        boolean result = this.updateById(itemInfo);
        // 检索索引快照 UPSERT（同事务，失败不阻断）
        searchIndexService.rebuild(itemInfo.getId());
        createVO.setItemId(String.valueOf(itemInfo.getId()));
        return result;
    }

    @Override
    public Page<ItemInfo> listByCondition(ItemInfoQueryVO queryVO) {
        LambdaQueryWrapper<ItemInfo> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ItemInfo::getUserId, queryVO.getUserId());
        // 回收站/已销毁物品不参与检索：移入回收站（全量删除）后同步记录置 DESTROYED(3)，
        // 彻底删除后 DESTROYED 同步记录被物理清除——故仅当存在未销毁的同步记录时物品仍在库；
        // 部分删除只扣数量、同步记录保留，物品正常可见（ItemSync.itemId = ItemInfo.id 字符串）
        // cast 产物携带连接默认 collation（utf8mb4_0900_ai_ci），与 general_ci 列比较报 1267，
        // 显式对齐 utf8mb4_general_ci（tbl_item_sync.item_id / tbl_item_info.user_id 均为该 collation）
        wrapper.exists("select 1 from tbl_item_sync s where s.item_id = cast(tbl_item_info.id as char) collate utf8mb4_general_ci"
                + " and s.user_id = tbl_item_info.user_id and (s.status is null or s.status <> "
                + SyncStatusEnum.DESTROYED.getCode() + ")");
        if (ObjectUtil.isNotEmpty(queryVO.getKeyword())) {
            String keyword = queryVO.getKeyword().trim();
            // 全信息匹配：名称/描述 + 分类值（名称/名称含关键词的未分类兜底）+ fields JSON
            // （标签组/属性组/品牌型号/序列号等结构化信息，泛称如「证件」可命中标签）
            wrapper.and(q -> q.like(ItemInfo::getName, keyword)
                    .or().like(ItemInfo::getDescription, keyword)
                    .or().like(ItemInfo::getCategory, keyword)
                    .or().like(ItemInfo::getFields, keyword));
        }
        if (ObjectUtil.isNotEmpty(queryVO.getStationId())) {
            wrapper.eq(ItemInfo::getStationId, queryVO.getStationId().trim());
        }
        if (queryVO.getStationType() != null) {
            wrapper.eq(ItemInfo::getStationType, queryVO.getStationType());
        }
        if (queryVO.getStatus() != null) {
            wrapper.eq(ItemInfo::getStatus, queryVO.getStatus());
        }
        if (ObjectUtil.isNotEmpty(queryVO.getCategory())) {
            wrapper.eq(ItemInfo::getCategory, queryVO.getCategory().trim());
        }
        if (ObjectUtil.isNotEmpty(queryVO.getCategoryList())) {
            // 多分类组查询（AI 泛称映射，如「证件」→ 身份证/护照/驾驶证/学历证书）
            wrapper.in(ItemInfo::getCategory, queryVO.getCategoryList());
        }
        if (queryVO.getLevel() != null) {
            wrapper.eq(ItemInfo::getLevel, queryVO.getLevel());
        }
        if (ObjectUtil.isNotEmpty(queryVO.getTag())) {
            // 标签随 fields JSON（element 10 标签组）落库，走模糊匹配
            wrapper.like(ItemInfo::getFields, queryVO.getTag().trim());
        }
        if (queryVO.getPriceMin() != null) {
            wrapper.ge(ItemInfo::getPrice, queryVO.getPriceMin());
        }
        if (queryVO.getPriceMax() != null) {
            wrapper.le(ItemInfo::getPrice, queryVO.getPriceMax());
        }
        if (queryVO.getCreateTimeStart() != null) {
            wrapper.ge(ItemInfo::getCreateTime, queryVO.getCreateTimeStart());
        }
        if (queryVO.getCreateTimeEnd() != null) {
            wrapper.le(ItemInfo::getCreateTime, queryVO.getCreateTimeEnd());
        }
        if (ObjectUtil.isNotEmpty(queryVO.getStationIds())) {
            // 多仓位组查询（AI 对话查询：仓库名称解析后的 id 组）
            wrapper.in(ItemInfo::getStationId, queryVO.getStationIds());
        }
        if (ObjectUtil.isNotEmpty(queryVO.getIdList())) {
            // 检索索引全文命中后的主键圈定（仅数字 id 入过滤，异常数据跳过）
            List<Long> idValues = queryVO.getIdList().stream()
                    .filter(ObjectUtil::isNotEmpty)
                    .map(s -> {
                        try {
                            return Long.parseLong(s.trim());
                        } catch (NumberFormatException e) {
                            return null;
                        }
                    })
                    .filter(java.util.Objects::nonNull)
                    .toList();
            if (!idValues.isEmpty()) {
                wrapper.in(ItemInfo::getId, idValues);
            } else {
                // 全部非法 id：强制空结果（不放大查询范围）
                wrapper.apply("1 = 0");
            }
        }
        // 排序字段白名单，防注入
        Map<String, SFunction<ItemInfo, ?>> sortColumns = Map.of(
                "created", ItemInfo::getCreateTime,
                "name", ItemInfo::getName,
                "price", ItemInfo::getPrice,
                "quantity", ItemInfo::getQuantity,
                "status", ItemInfo::getStatus
        );
        SFunction<ItemInfo, ?> sortColumn = sortColumns.getOrDefault(
                ObjectUtil.isEmpty(queryVO.getOrderBy()) ? "created" : queryVO.getOrderBy(),
                ItemInfo::getCreateTime);
        wrapper.orderBy(true, Boolean.TRUE.equals(queryVO.getAscending()), sortColumn);
        return this.page(new Page<>(queryVO.getPageNo(), queryVO.getPageSize()), wrapper);
    }

}
