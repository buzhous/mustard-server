package org.jeecg.modules.app.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.jeecg.modules.app.bean.vo.item.TreasureNearbyVO;

/**
 * 藏宝图附近清单服务（App 端「藏宝图」TAB）
 */
public interface ITreasureNearbyService {

    /**
     * 按定位查询附近藏宝图清单（官方发放的藏宝图，半径内按距离升序）
     *
     * @param latitude  查询点纬度
     * @param longitude 查询点经度
     * @param radiusKm  半径（公里），默认 10
     * @param page      页码
     * @param size      页大小
     */
    IPage<TreasureNearbyVO> nearby(double latitude, double longitude, double radiusKm, int page, int size);
}
