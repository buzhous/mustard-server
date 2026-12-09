package org.jeecg.modules.app.service;

import com.baomidou.mybatisplus.extension.service.IService;
import org.jeecg.modules.app.bean.vo.queue.*;
import org.jeecg.modules.app.entity.ItemSync;
import org.springframework.transaction.annotation.Transactional;


public interface IItemSyncService extends IService<ItemSync> {

    /**
     * 根据itemId查询物品同步记录
     *
     * @param itemId 物品ID
     * @return 物品同步记录
     */
    ItemSync getItemSyncByItemId(String itemId);

    /**
     * 根据itemId+userId查询物品同步记录（新口径：上传后所有操作一律以 itemId 定位，
     * localId 仅 add 首传关联使用）
     *
     * @param itemId 物品ID
     * @param userId 用户ID
     * @return 物品同步记录
     */
    ItemSync getItemSyncByItemIdAndUserId(String itemId, String userId);

    /**
     * 根据localId查询物品同步记录
     *
     * @param localId 物品本地Id（localId，非唯一）
     * @param queueId 队列ID
     * @return 物品同步记录
     */
    ItemSync getItemSyncByLocalId(String localId, String queueId);

    /**
     * 根据localId+userId查询物品同步记录
     *
     * @param localId 物品本地Id（localId，非唯一）
     * @param userId 用户ID
     * @return 物品同步记录
     */
    ItemSync getItemSyncByLocalIdAndUserId(String localId, String userId);

    /**
     * 检测线上物品ID是否存在
     *
     * @param syncVO 物品同步记录VO
     * @return 物品同步记录
     */
    ItemSync queryItemSync(MakeSyncIdReqVO syncVO);

    /**
     * 创建物品同步记录ID
     *
     * @param syncVO 物品同步记录VO
     * @return 物品同步记录
     */
    ItemSync makeSyncId(MakeSyncIdReqVO syncVO);

    /**
     * 物品新增上传
     */
    @Transactional(rollbackFor = Exception.class)
    boolean syncUploadAdd(ItemSyncReqVO syncReqVO);

    /**
     * 物品修改上传
     */
    @Transactional(rollbackFor = Exception.class)
    boolean syncUploadEdit(ItemSyncReqVO syncReqVO);

    /**
     * 物品销毁
     *
     * @param syncVO 物品同步记录VO
     * @return 是否销毁成功
     */
    boolean syncDestroy(ItemSyncReqVO syncVO);

    /**
     * 物品删除（进本人独立回收站，与殷墟隔离，不进公海）
     *
     * @param syncVO 物品同步记录VO
     * @return 是否删除成功
     */
    boolean syncDelete(ItemSyncReqVO syncVO);

    /**
     * 根据itemId+localId+userId查询物品同步记录（仅 add 首传关联与殷墟拾取建档使用；
     * 常规编辑/销毁/删除定位请用 getItemSyncByItemIdAndUserId）
     *
     * @param itemId 物品ID
     * @param localId 物品本地Id（localId，非唯一）
     * @param userId 用户ID
     * @return 物品同步记录
     */
    ItemSync queryItemSyncByItemId(String itemId, String localId, String userId);

    /**
     * 获取下载物品数据（单个）
     */
    ItemSyncDownloadRspVO syncDownload(ItemSyncDownloadReqVO syncVO);

    /**
     * 增量同步下载（基于时间戳）
     *
     * @param syncVO 下载请求（包含lastSyncTime）
     * @return 下载响应（包含需要新增/更新/删除的物品）
     */
    ItemSyncDownloadIncrementalRspVO syncDownloadIncremental(ItemSyncDownloadReqVO syncVO);

    /**
     * 物品摘要对账（两阶段轻量对账专用，GET 分页）：
     * 返回该用户全部同步行的轻量摘要（无 fields 等重字段），客户端每次启动
     * 据此与本地物品集合比对——一致则零明细流量完成对账；有差异（本地幽灵/
     * 缺失/版本过期）再触发全量明细拉取（forceFull 节流豁免）。
     * 幂等轻量读，不做 10s 拉取节流（仅受全局限流约束）
     */
    ItemSyncDigestRspVO syncDigest(String userId, Integer pageNo, Integer pageSize);

    /**
     * 该用户的同步记录总数（不滤 fields/status）：节流静默空响应据此回带 total，
     * 客户端发现本地与服务端条数不一致即触发全量重拉自愈（多端共享节流键时
     * 新端首拉被其他设备拉取节奏锁入静默空，无 total 则永久停留空状态）
     */
    long countUserSyncRows(String userId);

    /**
     * 无账本履历数据清扫（账本校对）：把「云端存活（fields 非空、非墓碑）+
     * 无任何 MIP 账本履历 + 来源不在白名单（admin 官方种子/official/storage）」
     * 的直插数据（种子/测试残留）逐件移入本人回收站（复用 syncDelete 链路，
     * 30 天可恢复）。逐件独立事务，单件失败跳过不阻断。
     *
     * @return 成功移入回收站的 itemId 列表
     */
    java.util.List<String> sweepNoLedger(String userId);

    /**
     * 从销毁物品记录同步物品（写入完整物品信息、库存与同步记录，返回同步后的记录）
     */
    ItemSync syncFromRuins(ItemSyncReqVO syncVO);

    /**
     * 批量同步上传
     *
     * @param batchVO 批量同步请求
     * @return 批量同步响应
     */
    org.jeecg.modules.app.bean.vo.queue.BatchItemSyncRspVO batchSyncUpload(org.jeecg.modules.app.bean.vo.queue.BatchItemSyncReqVO batchVO);

}
