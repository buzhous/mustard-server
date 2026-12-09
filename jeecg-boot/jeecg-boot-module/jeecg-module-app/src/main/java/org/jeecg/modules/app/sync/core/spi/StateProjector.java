package org.jeecg.modules.app.sync.core.spi;

import java.util.Collection;
import java.util.Map;

import org.jeecg.modules.app.sync.core.bean.StationSnapshot;

/**
 * SPI1 状态投影器：state 落库后同步业务表（业务侧实现，sync 不反向 import 业务）
 * <p>
 * put 投影 info/inventory/搜索索引 + v1 兼容行（混跑期 v1 客户端可见性依赖）；
 * 删除/销毁投影 v1 行墓碑 + info 出库 + 索引清理
 */
public interface StateProjector {

    /**
     * put 快照投影（新建/编辑/复活共用）
     *
     * @param payloadJson 整物品快照 JSON（put op 快照，结构同 v1 upload snapshot）
     * @param isNewItem   state 行不存在（新物品）：走 create 链路（含 inventoryId 生成回填）
     * @return 补齐后的 payload JSON（新建时回填 inventoryId；applier 据此更新 state 行）
     */
    String projectPut(String itemId, String uid, String payloadJson, boolean isNewItem);

    /** delete 落回收站投影：v1 行墓碑 + info 出库 + 索引清理 */
    void projectTombstone(String itemId, String uid);

    /** destroy 全量销毁投影：v1 行销毁标记 + info 出库 + 索引清理 */
    void projectDestroyed(String itemId, String uid);

    /** destroy 部分扣减投影：v1 行与 info 数量同步 */
    void projectQuantity(String itemId, String uid, int remainingQuantity);

    /**
     * changes 下发前从业务真源（info）补齐仓位快照（迁移行 payload 无 station，info 为权威）
     *
     * @return itemId → 仓位快照；缺失 info 的 itemId 不在返回 map 中
     */
    Map<String, StationSnapshot> loadStationSnapshots(Collection<String> itemIds);
}
