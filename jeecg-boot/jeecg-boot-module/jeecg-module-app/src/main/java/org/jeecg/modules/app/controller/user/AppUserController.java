package org.jeecg.modules.app.controller.user;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.json.JSONUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.system.base.controller.JeecgController;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.entity.UserAmount;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.bean.vo.login.ForgetPasswordVO;
import org.jeecg.modules.app.bean.vo.login.UserInfoVO;
import org.jeecg.modules.app.entity.UserConfig;
import org.jeecg.modules.app.service.IAppUserService;
import org.jeecg.modules.app.service.IUserConfigService;
import org.jeecg.modules.app.utils.AppAuthUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;


@Tag(name = "用户信息")
@RestController
@RequestMapping("/app/user")
public class AppUserController extends JeecgController<AppUser, IAppUserService> {

    @Autowired
    private IAppUserService iAppUserService;

    @Autowired
    private org.jeecg.modules.app.service.IUserAmountService iUserAmountService;

    @Autowired
    private IUserConfigService iUserConfigService;

    @Operation(summary = "获取用户信息")
    @GetMapping(value = "/info")
    public Result<UserInfoVO> info(HttpServletRequest request) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.ACCESS_DENIED);
        }
        AppUser appUser = iAppUserService.getUserInfoById(loginUser.getId());
        if (ObjectUtil.isEmpty(appUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        UserInfoVO userVO = JSONUtil.toBean(JSONUtil.toJsonStr(appUser), UserInfoVO.class);
        // 接收赠送开关存 tbl_user_config，JSON 转换不再自带，单独补充（未设置默认开启）
        UserConfig config = iUserConfigService.queryConfigByUserId(loginUser.getId());
        userVO.setGiftReceiveEnabled(config == null || config.getGiftReceiveEnabled() == null
                ? 1 : config.getGiftReceiveEnabled());
        // 附带积分余额
        UserAmount userAmount = iUserAmountService.queryByUserId(loginUser.getId());
        if (ObjectUtil.isEmpty(userAmount)) {
            iUserAmountService.createUserAmount(loginUser);
            userAmount = iUserAmountService.queryByUserId(loginUser.getId());
        }
        userVO.setPoints(userAmount == null || userAmount.getGoldCoinAmount() == null ? 0 : userAmount.getGoldCoinAmount());
        return Result.OK("", userVO);
    }

    @Operation(summary = "更新用户头像")
    @PostMapping(value = "/updateAvatar")
    public Result<Boolean> updateAvatar(@RequestBody AppUser appUser) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        boolean isUpdateSuccess = iAppUserService.updateAvatar(loginUser.getId(), appUser.getAvatar());
        if (!isUpdateSuccess) {
            throw new AppException(ExceptionEnum.DATA_UPDATE_ERROR);
        }
        return Result.OK(true);
    }

    @Operation(summary = "更新用户信息")
    @PostMapping(value = "/updateUser")
    public Result<Boolean> updateUser(@RequestBody AppUser appUser) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        appUser.setId(loginUser.getId());
        boolean isUpdateSuccess = iAppUserService.updateUserInfo(appUser);
        if (!isUpdateSuccess) {
            throw new AppException(ExceptionEnum.DATA_UPDATE_ERROR);
        }
        return Result.OK(true);
    }

    @Operation(summary = "设置是否允许接收赠送")
    @PostMapping(value = "/updateGiftReceiveEnabled")
    public Result<Boolean> updateGiftReceiveEnabled(@RequestParam Integer enabled) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        if (enabled == null || (enabled != 0 && enabled != 1)) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
        UserConfig config = iUserConfigService.queryConfigByUserId(loginUser.getId());
        boolean isUpdateSuccess;
        if (ObjectUtil.isEmpty(config)) {
            config = new UserConfig();
            config.setUserId(loginUser.getId());
            config.setGiftReceiveEnabled(enabled);
            isUpdateSuccess = iUserConfigService.createUserConfig(config);
        } else {
            config.setGiftReceiveEnabled(enabled);
            isUpdateSuccess = iUserConfigService.updateUserConfig(config);
        }
        if (!isUpdateSuccess) {
            throw new AppException(ExceptionEnum.DATA_UPDATE_ERROR);
        }
        return Result.OK(true);
    }

    @Operation(summary = "查询推送设置（未设置默认开启）")
    @GetMapping(value = "/pushSettings")
    public Result<Map<String, Integer>> pushSettings() {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        UserConfig config = iUserConfigService.queryConfigByUserId(loginUser.getId());
        Map<String, Integer> settings = new HashMap<>();
        settings.put("pushEnabled", defaultValue(config == null ? null : config.getPushEnabled()));
        settings.put("pushGiftEnabled", defaultValue(config == null ? null : config.getPushGiftEnabled()));
        settings.put("pushSystemEnabled", defaultValue(config == null ? null : config.getPushSystemEnabled()));
        return Result.OK(settings);
    }

    @Operation(summary = "更新推送设置（三项均可选传，非空项才更新：0-关闭，1-开启）")
    @PostMapping(value = "/updatePushSettings")
    public Result<Boolean> updatePushSettings(@RequestParam(required = false) Integer pushEnabled,
                                              @RequestParam(required = false) Integer pushGiftEnabled,
                                              @RequestParam(required = false) Integer pushSystemEnabled) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        // 至少一项传值且取值合法
        if (!isValidSwitch(pushEnabled) || !isValidSwitch(pushGiftEnabled) || !isValidSwitch(pushSystemEnabled)
                || (pushEnabled == null && pushGiftEnabled == null && pushSystemEnabled == null)) {
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR);
        }
        UserConfig config = iUserConfigService.queryConfigByUserId(loginUser.getId());
        if (ObjectUtil.isEmpty(config)) {
            config = new UserConfig();
            config.setUserId(loginUser.getId());
        }
        if (pushEnabled != null) {
            config.setPushEnabled(pushEnabled);
        }
        if (pushGiftEnabled != null) {
            config.setPushGiftEnabled(pushGiftEnabled);
        }
        if (pushSystemEnabled != null) {
            config.setPushSystemEnabled(pushSystemEnabled);
        }
        boolean isUpdateSuccess = ObjectUtil.isEmpty(config.getId())
                ? iUserConfigService.createUserConfig(config) : iUserConfigService.updateUserConfig(config);
        if (!isUpdateSuccess) {
            throw new AppException(ExceptionEnum.DATA_UPDATE_ERROR);
        }
        return Result.OK(true);
    }

    /** 开关取值校验：null 表示不更新（合法），传值必须为 0/1 */
    private boolean isValidSwitch(Integer value) {
        return value == null || value == 0 || value == 1;
    }

    private Integer defaultValue(Integer value) {
        return value == null ? 1 : value;
    }

    @Operation(summary = "忘记密码")
    @PostMapping(value = "/forgetPassword")
    public Result<Boolean> forgetPassword(@RequestBody ForgetPasswordVO vo) {
        AppUser appUser = AppAuthUtil.getUserInfo();
        if (appUser.getId() == null) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        if (!vo.getPassword().equals(vo.getPassword2())) {
            throw new AppException(ExceptionEnum.PASSWORD_NOT_MATCH);
        }
        AppUser appUserUpdate = new AppUser();
        appUserUpdate.setId(appUser.getId());
        appUserUpdate.setUsername(appUser.getUsername());
        appUserUpdate.setPassword(vo.getPassword());
        boolean result = iAppUserService.changePassword(appUserUpdate);
        return Result.OK(result);
    }

}
