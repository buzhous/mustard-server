package org.jeecg.modules.app.controller.treasure;

import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.bean.vo.item.TreasureNearbyVO;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.service.ITreasureNearbyService;
import org.jeecg.modules.app.utils.AppAuthUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 藏宝图玩法（App 端）：按定位查询附近藏宝图清单
 */
@Tag(name = "藏宝图玩法")
@Slf4j
@RestController
@RequestMapping("/app/item/treasure")
public class AppTreasureMapController {

    @Autowired
    private ITreasureNearbyService treasureNearbyService;

    @Operation(summary = "附近藏宝图清单（按定位半径过滤，距离升序）")
    @GetMapping("/nearby")
    public Result<IPage<TreasureNearbyVO>> nearby(
            @RequestParam Double latitude,
            @RequestParam Double longitude,
            @RequestParam(defaultValue = "10") Double radiusKm,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(treasureNearbyService.nearby(latitude, longitude, radiusKm, page, size));
    }
}
