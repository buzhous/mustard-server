package org.jeecg.modules.app.sync.core.bean;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Map;

/**
 * 同步 v2 上传 op（POST /app/sync/v2/ops 请求元素）
 * <p>
 * snapshot 为不透明 JSON（put 必带，整物品快照）；delete/destroy 仅需 itemId+hlc（destroy 可带 quantity）
 */
@Data
public class SyncOpDto implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String TYPE_PUT = "put";
    public static final String TYPE_DELETE = "delete";
    public static final String TYPE_DESTROY = "destroy";

    /** opId（ULID，幂等键） */
    @NotBlank
    private String opId;

    /** 物品全局主键 */
    @NotBlank
    private String itemId;

    /** 操作来源设备 */
    @NotBlank
    private String deviceId;

    /** HLC：{p, l, d 可省略（取 deviceId）} */
    private HlcDto hlc;

    /** put / delete / destroy */
    @NotBlank
    private String type;

    /** destroy 部分数量 */
    private Integer quantity;

    /** destroy 殷墟入池定位（可空） */
    private BigDecimal latitude;
    private BigDecimal longitude;

    /**
     * 整物品快照（put 必带，对协议层不透明）。
     * Map 形态：Spring Boot 4 升级到 Jackson 3 后，Jackson 2 的 JsonNode 无法被
     * 消息转换器反序列化（Type definition error 500），Map 在 Jackson 2/3 下均稳定
     */
    private Map<String, Object> snapshot;

    /** uid 由服务端登录态回填，客户端不可传 */
    private String uid;

    /** HLC 请求体形状（d 可空） */
    public static class HlcDto implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private long p;
        private int l;
        private String d;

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
    }

    /** 解析为裁决用 Hlc（d 缺省取 deviceId） */
    public org.jeecg.modules.app.sync.core.Hlc toHlc() {
        HlcDto h = getHlc();
        if (h == null) {
            throw new IllegalArgumentException("hlc is required");
        }
        String d = h.getD();
        if (d == null || d.isEmpty()) {
            d = getDeviceId();
        }
        return new org.jeecg.modules.app.sync.core.Hlc(h.getP(), h.getL(), d);
    }
}
