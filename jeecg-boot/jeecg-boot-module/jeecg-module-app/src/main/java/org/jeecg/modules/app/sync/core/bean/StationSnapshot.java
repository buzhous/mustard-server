package org.jeecg.modules.app.sync.core.bean;

/**
 * 仓位快照（changes 下发补齐用）
 */
public class StationSnapshot {

    private String stationId;
    private Integer stationType;

    public StationSnapshot() {
    }

    public StationSnapshot(String stationId, Integer stationType) {
        this.stationId = stationId;
        this.stationType = stationType;
    }

    public String getStationId() {
        return stationId;
    }

    public void setStationId(String stationId) {
        this.stationId = stationId;
    }

    public Integer getStationType() {
        return stationType;
    }

    public void setStationType(Integer stationType) {
        this.stationType = stationType;
    }
}
