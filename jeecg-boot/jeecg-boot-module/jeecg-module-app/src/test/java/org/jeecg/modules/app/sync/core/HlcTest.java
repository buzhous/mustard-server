package org.jeecg.modules.app.sync.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HLC 总序比较测试（规格 2.2：p → l → d 字典序，无歧义全序）
 */
public class HlcTest {

    @Test
    void compareByPhysicalFirst() {
        assertTrue(Hlc.compare(new Hlc(1001, 0, "a"), new Hlc(1000, 99, "z")) > 0);
        assertTrue(Hlc.compare(new Hlc(999, 99, "z"), new Hlc(1000, 0, "a")) < 0);
    }

    @Test
    void compareByLogicalOnEqualPhysical() {
        assertTrue(Hlc.compare(new Hlc(1000, 1, "a"), new Hlc(1000, 0, "z")) > 0);
        assertTrue(Hlc.compare(new Hlc(1000, 0, "z"), new Hlc(1000, 1, "a")) < 0);
    }

    @Test
    void compareByDeviceOnEqualPhysicalAndLogical() {
        // d 字典序：a < b（小者旧）
        assertTrue(Hlc.compare(new Hlc(1000, 5, "b"), new Hlc(1000, 5, "a")) > 0);
        assertEquals(0, Hlc.compare(new Hlc(1000, 5, "dev"), new Hlc(1000, 5, "dev")));
    }

    @Test
    void nullDeviceTreatedAsEmpty() {
        assertEquals(0, Hlc.compare(new Hlc(1000, 5, null), new Hlc(1000, 5, "")));
    }

    @Test
    void nullArgumentsOrdered() {
        assertTrue(Hlc.compare(null, new Hlc(1, 0, "a")) < 0);
        assertTrue(Hlc.compare(new Hlc(1, 0, "a"), null) > 0);
        assertEquals(0, Hlc.compare(null, null));
    }

    @Test
    void staleCheckIsInclusive() {
        // op.hlc <= state.version 即 stale（等于也算旧）
        assertTrue(Hlc.isStale(new Hlc(1000, 0, "a"), new Hlc(1000, 0, "a")));
        assertTrue(Hlc.isStale(new Hlc(999, 0, "a"), new Hlc(1000, 0, "a")));
        assertFalse(Hlc.isStale(new Hlc(1001, 0, "a"), new Hlc(1000, 0, "a")));
        // p/l 全等时 d 字典序大者更新
        assertFalse(Hlc.isStale(new Hlc(1000, 0, "b"), new Hlc(1000, 0, "a")));
    }
}
