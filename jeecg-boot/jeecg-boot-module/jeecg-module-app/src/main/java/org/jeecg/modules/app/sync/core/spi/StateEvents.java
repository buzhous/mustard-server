package org.jeecg.modules.app.sync.core.spi;

import java.math.BigDecimal;

/**
 * SPI3 状态事件处理器：回收站 / 殷墟 / MIP 账本（业务侧实现，复用现有业务服务）
 */
public interface StateEvents {

    /** delete 落本人回收站（30 天保留窗口），回收站快照取自 payload */
    boolean dropToRecycle(String itemId, String uid, String payloadJson);

    /**
     * destroy 业务（殷墟入池 + MIP 账本 + 库存扣减）
     *
     * @param quantity 部分数量；null 视为全量
     * @param hlcP     op HLC 物理分量（账本幂等键成分）
     * @param hlcL     op HLC 逻辑分量
     * @return 全量=FULL（置销毁终态）；部分=PARTIAL（携带扣减后剩余库存数量）
     */
    DestroyOutcome destroy(String itemId, String uid, String payloadJson, Integer quantity,
                           BigDecimal latitude, BigDecimal longitude, long hlcP, int hlcL);

    /** put 复活：该物品全部在站回收站行置「已恢复」 */
    void clearRecycleOnRevive(String itemId, String uid);

    /** put 复活 MIP 账本事件（revive，幂等键含 op HLC） */
    void appendReviveLineage(String itemId, String uid, String localId, long hlcP, int hlcL);

    /** destroy 业务结果 */
    class DestroyOutcome {

        public static final int FULL = 0;
        public static final int PARTIAL = 1;

        private final int kind;
        private final int remainingQuantity;

        private DestroyOutcome(int kind, int remainingQuantity) {
            this.kind = kind;
            this.remainingQuantity = remainingQuantity;
        }

        public static DestroyOutcome full() {
            return new DestroyOutcome(FULL, 0);
        }

        public static DestroyOutcome partial(int remainingQuantity) {
            return new DestroyOutcome(PARTIAL, remainingQuantity);
        }

        public int getKind() {
            return kind;
        }

        public boolean isFull() {
            return kind == FULL;
        }

        public int getRemainingQuantity() {
            return remainingQuantity;
        }
    }
}
