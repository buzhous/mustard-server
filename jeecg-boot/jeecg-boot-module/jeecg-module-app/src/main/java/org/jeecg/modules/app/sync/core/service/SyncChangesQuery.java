package org.jeecg.modules.app.sync.core.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.sync.core.bean.StationSnapshot;
import org.jeecg.modules.app.sync.core.bean.SyncChangesVo;
import org.jeecg.modules.app.sync.core.bean.SyncOpDto;
import org.jeecg.modules.app.sync.core.entity.ItemState;
import org.jeecg.modules.app.sync.core.mapper.ItemStateMapper;
import org.jeecg.modules.app.sync.core.spi.StateProjector;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 同步 v2 changes 增量协议（规格 2.5）：
 * <ul>
 *   <li>双游标 (update_time, item_id) 分页，update_time 毫秒精度（datetime(3)）</li>
 *   <li>items[] 存活行完整快照（station 从 info 权威补齐）；tombstones[] status&gt;0 行
 *       （回收站 30 天窗口 / 销毁终态）</li>
 *   <li>forceFull 全量下发不受节流限制（节流由 Controller 层处理）</li>
 *   <li>total=存活总数（一次性自愈告警钩子）</li>
 * </ul>
 */
@Slf4j
@Service
public class SyncChangesQuery {

    /** 回收站墓碑下发窗口（与 tbl_item_recycle 30 天保留一致） */
    public static final int TOMBSTONE_WINDOW_DAYS = 30;

    @Autowired
    private ItemStateMapper stateMapper;

    @Autowired
    private StateProjector projector;

    public SyncChangesVo query(String uid, Long cursorTime, String cursorId, int pageSize) {
        long effectiveCursorTime = cursorTime == null ? 0L : cursorTime;
        String effectiveCursorId = cursorId == null ? "" : cursorId;
        Date cursorDate = effectiveCursorTime <= 0 ? new Date(0L) : new Date(effectiveCursorTime);

        // 双游标：update_time 严格大于，同刻按 item_id 字典序续页（每页多取 1 行判 hasMore）
        LambdaQueryWrapper<ItemState> qw = new LambdaQueryWrapper<>();
        qw.eq(ItemState::getUid, uid)
                .and(w -> w.gt(ItemState::getUpdateTime, cursorDate)
                        .or(w2 -> w2.eq(ItemState::getUpdateTime, cursorDate)
                                .gt(ItemState::getItemId, effectiveCursorId)))
                .orderByAsc(ItemState::getUpdateTime)
                .orderByAsc(ItemState::getItemId)
                .last("LIMIT " + (pageSize + 1));
        List<ItemState> rows = stateMapper.selectList(qw);

        boolean hasMore = rows.size() > pageSize;
        if (hasMore) {
            rows = rows.subList(0, pageSize);
        }

        SyncChangesVo vo = new SyncChangesVo();
        Date tombstoneWindow = new Date(System.currentTimeMillis()
                - TOMBSTONE_WINDOW_DAYS * 24L * 3600L * 1000L);

        List<String> aliveItemIds = rows.stream()
                .filter(r -> r.getStatus() != null && r.getStatus() == SyncOpApplier.STATUS_ALIVE)
                .map(ItemState::getItemId)
                .toList();
        Map<String, StationSnapshot> stations = aliveItemIds.isEmpty()
                ? Map.of() : projector.loadStationSnapshots(aliveItemIds);

        for (ItemState row : rows) {
            int status = row.getStatus() == null ? SyncOpApplier.STATUS_ALIVE : row.getStatus();
            if (status == SyncOpApplier.STATUS_ALIVE) {
                SyncChangesVo.ItemRow item = new SyncChangesVo.ItemRow();
                item.setItemId(row.getItemId());
                item.setVersionHlc(toHlcDto(new org.jeecg.modules.app.sync.core.Hlc(
                        row.getVersionP(), row.getVersionL(), row.getVersionD())));
                item.setPayload(row.getPayload());
                StationSnapshot station = stations.get(row.getItemId());
                if (station != null) {
                    item.setStationId(station.getStationId());
                    item.setStationType(station.getStationType());
                }
                vo.getItems().add(item);
            } else {
                // 过期墓碑不再下发（回收站物理清除后收敛靠全量对账）
                if (row.getUpdateTime() != null && row.getUpdateTime().before(tombstoneWindow)) {
                    continue;
                }
                SyncChangesVo.TombstoneRow tombstone = new SyncChangesVo.TombstoneRow();
                tombstone.setItemId(row.getItemId());
                tombstone.setStatus(status);
                tombstone.setUpdatedAt(row.getUpdateTime() == null ? null : row.getUpdateTime().getTime());
                vo.getTombstones().add(tombstone);
            }
        }

        if (!rows.isEmpty()) {
            ItemState last = rows.get(rows.size() - 1);
            vo.setCursorTime(last.getUpdateTime() == null ? null : last.getUpdateTime().getTime());
            vo.setCursorId(last.getItemId());
        } else {
            vo.setCursorTime(effectiveCursorTime <= 0 ? System.currentTimeMillis() : effectiveCursorTime);
            vo.setCursorId(effectiveCursorId);
        }
        vo.setHasMore(hasMore);
        vo.setServerTime(System.currentTimeMillis());
        vo.setTotal(stateMapper.selectCount(new LambdaQueryWrapper<ItemState>()
                .eq(ItemState::getUid, uid)
                .eq(ItemState::getStatus, SyncOpApplier.STATUS_ALIVE)));
        return vo;
    }

    private SyncOpDto.HlcDto toHlcDto(org.jeecg.modules.app.sync.core.Hlc hlc) {
        SyncOpDto.HlcDto dto = new SyncOpDto.HlcDto();
        dto.setP(hlc.getP());
        dto.setL(hlc.getL());
        dto.setD(hlc.getD());
        return dto;
    }
}
