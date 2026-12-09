package org.jeecg.modules.app.sync.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jeecg.modules.app.sync.core.bean.OpApplyResult;
import org.jeecg.modules.app.sync.core.bean.SyncOpDto;
import org.jeecg.modules.app.sync.core.entity.ItemOpLog;
import org.jeecg.modules.app.sync.core.entity.ItemState;
import org.jeecg.modules.app.sync.core.mapper.ItemOpLogMapper;
import org.jeecg.modules.app.sync.core.mapper.ItemStateMapper;
import org.jeecg.modules.app.sync.core.service.SyncOpApplier;
import org.jeecg.modules.app.sync.core.spi.OpLockChecker;
import org.jeecg.modules.app.sync.core.spi.StateEvents;
import org.jeecg.modules.app.sync.core.spi.StateEvents.DestroyOutcome;
import org.jeecg.modules.app.sync.core.spi.StateProjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.lang.reflect.Field;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * op 应用规则矩阵单测（规格第七节）：新/旧/同 HLC、幂等重放、locked、跨账号、
 * 回收站 put 复活、destroy 后 put rejected、部分数量 destroy、异常结果码
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class SyncOpApplierTest {

    private static final String UID = "u1";
    private static final String OTHER_UID = "u2";
    private static final String ITEM = "1000001";

    @Mock
    private ItemStateMapper stateMapper;

    @Mock
    private ItemOpLogMapper opLogMapper;

    @Mock
    private OpLockChecker lockChecker;

    @Mock
    private StateProjector projector;

    @Mock
    private StateEvents stateEvents;

    private SyncOpApplier applier;

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() throws Exception {
        applier = new SyncOpApplier();
        inject("stateMapper", stateMapper);
        inject("opLogMapper", opLogMapper);
        inject("lockChecker", lockChecker);
        inject("projector", projector);
        inject("stateEvents", stateEvents);
        // 幂等默认：opId 无历史记录
        when(opLogMapper.selectById(anyString())).thenReturn(null);
        when(opLogMapper.insert(any(ItemOpLog.class))).thenReturn(1);
        when(stateMapper.insert(any(ItemState.class))).thenReturn(1);
        when(stateMapper.updateById(any(ItemState.class))).thenReturn(1);
        when(stateMapper.selectById(anyString())).thenReturn(null);
        lenient().when(lockChecker.isItemLocked(anyString())).thenReturn(false);
        lenient().when(projector.projectPut(anyString(), anyString(), anyString(), anyBoolean()))
                .thenAnswer(inv -> inv.getArgument(2));
    }

    private void inject(String fieldName, Object value) throws Exception {
        Field f = SyncOpApplier.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        f.set(applier, value);
    }

    private ItemState state(long p, int l, String d, int status, String uid) {
        ItemState s = new ItemState();
        s.setItemId(ITEM);
        s.setUid(uid);
        s.setVersionP(p);
        s.setVersionL(l);
        s.setVersionD(d);
        s.setStatus(status);
        s.setPayload("{\"itemId\":\"" + ITEM + "\",\"quantity\":5}");
        s.setUpdateTime(new Date());
        return s;
    }

    private SyncOpDto op(String opId, String type, long p, int l, String snapshotJson) throws Exception {
        SyncOpDto op = new SyncOpDto();
        op.setOpId(opId);
        op.setItemId(ITEM);
        op.setDeviceId("dev-a");
        SyncOpDto.HlcDto hlc = new SyncOpDto.HlcDto();
        hlc.setP(p);
        hlc.setL(l);
        op.setHlc(hlc);
        op.setType(type);
        if (snapshotJson != null) {
            op.setSnapshot(json.readTree(snapshotJson));
        }
        return op;
    }

    private SyncOpDto putOp(String opId, long p, int l) throws Exception {
        return op(opId, "put", p, l, "{\"itemId\":\"" + ITEM + "\",\"name\":\"n\",\"quantity\":1}");
    }

    // ---- put 新建 ----

    @Test
    void putOnMissingStateCreatesAliveRow() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(null);
        // 新建路径 dispatch 后重读（同事务可见），mock 返回 insert 的行
        ItemState[] inserted = new ItemState[1];
        when(stateMapper.insert(any(ItemState.class))).thenAnswer(inv -> {
            inserted[0] = inv.getArgument(0);
            return 1;
        });
        when(stateMapper.selectById(ITEM)).thenAnswer(inv -> inserted[0]);
        OpApplyResult r = applier.apply(putOp("op1", 5000, 0), UID);

        assertEquals(OpApplyResult.APPLIED, r.getResult());
        verify(projector).projectPut(eq(ITEM), eq(UID), anyString(), eq(true));
        ArgumentCaptor<ItemState> captor = ArgumentCaptor.forClass(ItemState.class);
        verify(stateMapper).insert(captor.capture());
        assertEquals(SyncOpApplier.STATUS_ALIVE, captor.getValue().getStatus());
        assertEquals(5000L, captor.getValue().getVersionP());
        assertEquals(UID, captor.getValue().getUid());
        // 响应 stateHlc = 落库后版本（新建路径重读）
        assertNotNull(r.getStateHlc());
        assertEquals(5000L, r.getStateHlc().getP());
    }

    // ---- put 编辑 / 复活 ----

    @Test
    void putOnAliveStateOverwrites() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, UID));
        OpApplyResult r = applier.apply(putOp("op1", 5000, 0), UID);

        assertEquals(OpApplyResult.APPLIED, r.getResult());
        ArgumentCaptor<ItemState> captor = ArgumentCaptor.forClass(ItemState.class);
        verify(stateMapper).updateById(captor.capture());
        assertEquals(SyncOpApplier.STATUS_ALIVE, captor.getValue().getStatus());
        assertEquals(5000L, captor.getValue().getVersionP());
        verify(stateEvents, never()).clearRecycleOnRevive(anyString(), anyString());
    }

    @Test
    void putOnTombstonedStateRevives() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 1, UID));
        OpApplyResult r = applier.apply(putOp("op1", 5000, 0), UID);

        assertEquals(OpApplyResult.APPLIED, r.getResult());
        // 编辑复活：清回收站 + MIP 复活账本
        verify(stateEvents).clearRecycleOnRevive(eq(ITEM), eq(UID));
        verify(stateEvents).appendReviveLineage(eq(ITEM), eq(UID), any(), eq(5000L), eq(0));
        ArgumentCaptor<ItemState> captor = ArgumentCaptor.forClass(ItemState.class);
        verify(stateMapper).updateById(captor.capture());
        assertEquals(SyncOpApplier.STATUS_ALIVE, captor.getValue().getStatus());
    }

    @Test
    void putOnDestroyedStateRejected() throws Exception {
        // 防殷墟双归属：销毁终态不可复活（S8）
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 2, UID));
        OpApplyResult r = applier.apply(putOp("op1", 5000, 0), UID);

        assertEquals(OpApplyResult.REJECTED, r.getResult());
        verify(stateMapper, never()).updateById(any(ItemState.class));
        verify(projector, never()).projectPut(anyString(), anyString(), anyString(), anyBoolean());
    }

    // ---- HLC 裁决 ----

    @Test
    void stalePutNotApplied() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(5000, 0, "dev-b", 0, UID));
        OpApplyResult r = applier.apply(putOp("op1", 4000, 9), UID);

        assertEquals(OpApplyResult.STALE, r.getResult());
        verify(stateMapper, never()).updateById(any(ItemState.class));
        verify(stateMapper, never()).insert(any(ItemState.class));
    }

    @Test
    void samePhysicalLowerLogicalIsStale() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(5000, 3, "dev-b", 0, UID));
        OpApplyResult r = applier.apply(putOp("op1", 5000, 2), UID);
        assertEquals(OpApplyResult.STALE, r.getResult());
    }

    @Test
    void sameHlcHigherDeviceWins() throws Exception {
        // p/l 全等比 d 字典序：dev-b > dev-a → op 胜出 applied
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(5000, 3, "dev-a", 0, UID));
        SyncOpDto higher = putOp("op1", 5000, 3);
        higher.setDeviceId("dev-b");
        OpApplyResult r = applier.apply(higher, UID);
        assertEquals(OpApplyResult.APPLIED, r.getResult());
    }

    @Test
    void identicalHlcIsStale() throws Exception {
        // p/l/d 全等（同设备同 HLC 重发）→ 不应用，靠 opId 幂等与拉取收敛
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(5000, 3, "dev-a", 0, UID));
        OpApplyResult r = applier.apply(putOp("op1", 5000, 3), UID);
        assertEquals(OpApplyResult.STALE, r.getResult());
    }

    // ---- 幂等 / 归属 / 锁 ----

    @Test
    void replayedOpIdReturnsFirstResult() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(5000, 0, "dev-a", 0, UID));
        ItemOpLog logged = new ItemOpLog();
        logged.setOpId("op1");
        logged.setResult(OpApplyResult.APPLIED);
        when(opLogMapper.selectById("op1")).thenReturn(logged);

        OpApplyResult r = applier.apply(putOp("op1", 4000, 0), UID);
        assertEquals(OpApplyResult.APPLIED, r.getResult());
        // 重传不重复应用、不重复记日志
        verify(stateMapper, never()).updateById(any(ItemState.class));
        verify(opLogMapper, never()).insert(any(ItemOpLog.class));
    }

    @Test
    void crossUidOpRejected() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, OTHER_UID));
        OpApplyResult r = applier.apply(putOp("op1", 5000, 0), UID);
        assertEquals(OpApplyResult.REJECTED, r.getResult());
        verify(stateMapper, never()).updateById(any(ItemState.class));
    }

    @Test
    void lockedOpRejected() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, UID));
        when(lockChecker.isItemLocked(ITEM)).thenReturn(true);
        OpApplyResult r = applier.apply(putOp("op1", 5000, 0), UID);
        assertEquals(OpApplyResult.LOCKED, r.getResult());
        verify(stateMapper, never()).updateById(any(ItemState.class));
    }

    // ---- delete ----

    @Test
    void deleteOnAliveStateTomstones() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, UID));
        OpApplyResult r = applier.apply(op("op1", "delete", 5000, 0, null), UID);

        assertEquals(OpApplyResult.APPLIED, r.getResult());
        verify(stateEvents).dropToRecycle(eq(ITEM), eq(UID), anyString());
        ArgumentCaptor<ItemState> captor = ArgumentCaptor.forClass(ItemState.class);
        verify(stateMapper).updateById(captor.capture());
        assertEquals(SyncOpApplier.STATUS_TOMBSTONED, captor.getValue().getStatus());
        verify(projector).projectTombstone(eq(ITEM), eq(UID));
    }

    @Test
    void deleteOnTombstonedStateIdempotent() throws Exception {
        // 已在回收站：幂等收敛，不重复落回收站行（S6 口径）
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 1, UID));
        OpApplyResult r = applier.apply(op("op1", "delete", 5000, 0, null), UID);
        assertEquals(OpApplyResult.APPLIED, r.getResult());
        verify(stateEvents, never()).dropToRecycle(anyString(), anyString(), anyString());
    }

    @Test
    void deleteOnMissingStateConverges() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(null);
        OpApplyResult r = applier.apply(op("op1", "delete", 5000, 0, null), UID);
        assertEquals(OpApplyResult.APPLIED, r.getResult());
        verify(stateEvents, never()).dropToRecycle(anyString(), anyString(), anyString());
    }

    @Test
    void deleteOnDestroyedStateRejected() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 2, UID));
        OpApplyResult r = applier.apply(op("op1", "delete", 5000, 0, null), UID);
        assertEquals(OpApplyResult.REJECTED, r.getResult());
    }

    // ---- destroy ----

    @Test
    void fullDestroySetsTerminalStatus() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, UID));
        when(stateEvents.destroy(eq(ITEM), eq(UID), anyString(), eq(null), any(), any(), eq(5000L), eq(0)))
                .thenReturn(DestroyOutcome.full());
        OpApplyResult r = applier.apply(op("op1", "destroy", 5000, 0, null), UID);

        assertEquals(OpApplyResult.APPLIED, r.getResult());
        ArgumentCaptor<ItemState> captor = ArgumentCaptor.forClass(ItemState.class);
        verify(stateMapper).updateById(captor.capture());
        assertEquals(SyncOpApplier.STATUS_DESTROYED, captor.getValue().getStatus());
        verify(projector).projectDestroyed(eq(ITEM), eq(UID));
    }

    @Test
    void partialDestroyPatchesQuantity() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, UID));
        when(stateEvents.destroy(eq(ITEM), eq(UID), anyString(), eq(2), any(), any(), eq(5000L), eq(0)))
                .thenReturn(DestroyOutcome.partial(3));
        SyncOpDto d = op("op1", "destroy", 5000, 0, null);
        d.setQuantity(2);
        OpApplyResult r = applier.apply(d, UID);

        assertEquals(OpApplyResult.APPLIED, r.getResult());
        ArgumentCaptor<ItemState> captor = ArgumentCaptor.forClass(ItemState.class);
        verify(stateMapper).updateById(captor.capture());
        // 状态保持存活 + payload.quantity 同步剩余
        assertEquals(SyncOpApplier.STATUS_ALIVE, captor.getValue().getStatus());
        assertTrue(captor.getValue().getPayload().contains("\"quantity\":3"));
        verify(projector).projectQuantity(eq(ITEM), eq(UID), eq(3));
    }

    @Test
    void destroyOnDestroyedStateRejected() throws Exception {
        // S6：后到者撞终态 rejected，幂等收敛为已销毁
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 2, UID));
        OpApplyResult r = applier.apply(op("op1", "destroy", 5000, 0, null), UID);
        assertEquals(OpApplyResult.REJECTED, r.getResult());
        verify(stateEvents, never()).destroy(anyString(), anyString(), anyString(), any(), any(), any(), eq(5000L), eq(0));
    }

    // ---- 参数校验（无副作用 rejected） ----

    @Test
    void invalidTypeRejected() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, UID));
        OpApplyResult r = applier.apply(op("op1", "patch", 5000, 0, null), UID);
        assertEquals(OpApplyResult.REJECTED, r.getResult());
    }

    @Test
    void putWithoutSnapshotRejected() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, UID));
        OpApplyResult r = applier.apply(op("op1", "put", 5000, 0, null), UID);
        assertEquals(OpApplyResult.REJECTED, r.getResult());
    }

    @Test
    void zeroQuantityDestroyRejected() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(4000, 0, "dev-a", 0, UID));
        SyncOpDto d = op("op1", "destroy", 5000, 0, null);
        d.setQuantity(0);
        OpApplyResult r = applier.apply(d, UID);
        assertEquals(OpApplyResult.REJECTED, r.getResult());
    }

    // ---- op 日志全量留痕 ----

    @Test
    void opLogRecordedWithResult() throws Exception {
        when(stateMapper.selectByItemIdForUpdate(ITEM)).thenReturn(state(5000, 0, "dev-b", 0, UID));
        applier.apply(putOp("op1", 4000, 0), UID);

        ArgumentCaptor<ItemOpLog> captor = ArgumentCaptor.forClass(ItemOpLog.class);
        verify(opLogMapper).insert(captor.capture());
        assertEquals("op1", captor.getValue().getOpId());
        assertEquals(OpApplyResult.STALE, captor.getValue().getResult());
        assertEquals(4000L, captor.getValue().getHlcP());
        assertEquals("dev-a", captor.getValue().getDeviceId());
    }
}
