package org.jeecg.modules.app.mapper;

import org.jeecg.modules.app.entity.ItemSync;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * @Description: 物品同步
 * @Author: jeecg-boot
 * @Date:   2026-03-26
 * @Version: V1.0
 */
public interface ItemSyncMapper extends BaseMapper<ItemSync> {

    /**
     * 条件原子标记销毁：仅未销毁状态可翻转，防止重复销毁并发覆盖
     *
     * @param id      同步记录ID
     * @param status  目标状态（SyncStatusEnum.DESTROYED）
     * @param version 新版本号
     * @return 影响行数（0表示已销毁）
     */
    @Update("UPDATE tbl_item_sync SET status = #{status}, version = #{version}, update_time = NOW(3) "
            + "WHERE id = #{id} AND (status IS NULL OR status <> #{status})")
    int markDestroyedIfNot(@Param("id") Long id, @Param("status") Integer status, @Param("version") Integer version);

    /**
     * 软墓碑内容清除（彻底删除/回收站过期由物理硬删改为内容清除）：
     * 物理硬删会使删除广播载体消失，他端离线设备永远感知不到物品已被彻底删除（幽灵残留）。
     * 清空全部内容列（隐私收敛），保留 local_id/user_id/item_id/status 供 needDeleteList 持续广播；
     * fields 置 '[]'（非空串）以通过增量拉取的空骨架行过滤，保证墓碑继续被广播。
     * 仅已销毁（status=3）行可清除，重复执行幂等。
     *
     * @return 影响行数
     */
    @Update("UPDATE tbl_item_sync SET name = NULL, icon = NULL, quantity = 0, level = 0, "
            + "price = 0, description = NULL, sort = 0, fields = '[]', extend_data = NULL, "
            + "attributes = NULL, tags = NULL, update_time = NOW(3) "
            + "WHERE local_id = #{localId} AND user_id = #{userId} AND item_id = #{itemId} AND status = #{status}")
    int markPurgedIfDestroyed(@Param("localId") String localId, @Param("userId") String userId,
                              @Param("itemId") String itemId, @Param("status") Integer status);

    /**
     * 软墓碑到期硬删（GC）：内容已清除（fields='[]'）且超过保留期的销毁行物理出库。
     * 内容未清除的正常墓碑（回收站恢复窗口内）不受影响；残余幽灵由客户端每日全量对账兜底。
     *
     * @return 物理删除行数
     */
    @Update("DELETE FROM tbl_item_sync WHERE status = #{status} AND fields = '[]' "
            + "AND update_time < DATE_SUB(NOW(), INTERVAL #{retainDays} DAY)")
    int purgeAgedDestroyedRows(@Param("status") Integer status, @Param("retainDays") Integer retainDays);

}
