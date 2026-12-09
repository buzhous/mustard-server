package org.jeecg.modules.app.sync.core.spi;

/**
 * SPI2 业务锁检查器：op 应用前的业务锁拦截（业务侧实现）
 * <p>
 * 在途转入/移库单、托管赠送锁期间端上 op 一律返回 locked
 * （「锁定期间的端上编辑让位于单据」，与 v1 语义一致）
 */
public interface OpLockChecker {

    boolean isItemLocked(String itemId);
}
