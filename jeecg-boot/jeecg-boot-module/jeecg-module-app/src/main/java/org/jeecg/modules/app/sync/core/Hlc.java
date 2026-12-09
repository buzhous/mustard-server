package org.jeecg.modules.app.sync.core;

import java.io.Serializable;

/**
 * 同步 v2 混合逻辑时钟（HLC）值对象：{p 物理毫秒, l 逻辑计数, d 设备分量}
 * <p>
 * 总序比较（规格 2.2）：p 大者胜 → p 全等比 l → l 全等比 d 字典序。
 * 客户端 op 携带 hlc（d 可省略，取 op.deviceId）；服务端直写 d='server'。
 */
public class Hlc implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 服务端直写设备分量（SyncStateWriter 生成版本使用） */
    public static final String DEVICE_SERVER = "server";

    private long p;
    private int l;
    private String d;

    public Hlc() {
    }

    public Hlc(long p, int l, String d) {
        this.p = p;
        this.l = l;
        this.d = d;
    }

    /** 全零 HLC（无版本基线，state 新建前的占位） */
    public static Hlc zero() {
        return new Hlc(0L, 0, "");
    }

    /**
     * 总序比较：正数 = a 更新，负数 = b 更新，0 = 完全相等
     */
    public static int compare(Hlc a, Hlc b) {
        if (a == null && b == null) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        if (a.p != b.p) {
            return Long.compare(a.p, b.p);
        }
        if (a.l != b.l) {
            return Integer.compare(a.l, b.l);
        }
        String da = a.d == null ? "" : a.d;
        String db = b.d == null ? "" : b.d;
        return da.compareTo(db);
    }

    /** op.hlc 是否不高于 state.version（stale 判定：<= state 即拒绝应用） */
    public static boolean isStale(Hlc op, Hlc state) {
        return compare(op, state) <= 0;
    }

    public long getP() {
        return p;
    }

    public void setP(long p) {
        this.p = p;
    }

    public int getL() {
        return l;
    }

    public void setL(int l) {
        this.l = l;
    }

    public String getD() {
        return d;
    }

    public void setD(String d) {
        this.d = d;
    }

    @Override
    public String toString() {
        return "Hlc{p=" + p + ", l=" + l + ", d=" + d + "}";
    }
}
