package org.jeecg.modules.app.controller.message;

import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.message.entity.AppMessageEntity;
import org.jeecg.modules.app.message.service.IAppMessageService;
import org.jeecg.modules.app.utils.AppAuthUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * App 消息中心接口（Controller 只做登录态与参数校验转发）
 */
@Slf4j
@Tag(name = "消息中心")
@RestController
@RequestMapping("/app/message")
public class AppMessageController {

    @Autowired
    private IAppMessageService appMessageService;

    @Operation(summary = "消息列表（msgType 可选筛选：gift/system；create_time 倒序分页）")
    @GetMapping(value = "/list")
    public Result<IPage<AppMessageEntity>> list(@RequestParam(defaultValue = "1") Integer pageNo,
                                                @RequestParam(defaultValue = "10") Integer pageSize,
                                                @RequestParam(required = false) String msgType) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(appMessageService.queryMessageList(loginUser.getId(), msgType, pageNo, pageSize));
    }

    @Operation(summary = "未读数（含 total/gift/system 分类，供角标）")
    @GetMapping(value = "/unreadCount")
    public Result<Map<String, Long>> unreadCount() {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(appMessageService.unreadCount(loginUser.getId()));
    }

    @Operation(summary = "标记已读（messageId 空则全部已读）")
    @PostMapping(value = "/read")
    public Result<Boolean> read(@RequestParam(required = false) String messageId) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        appMessageService.read(loginUser.getId(), messageId);
        return Result.OK(true);
    }

    @Operation(summary = "删除消息（逻辑删除，校验归属）")
    @PostMapping(value = "/delete")
    public Result<Boolean> delete(@RequestParam String messageId) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        if (!appMessageService.delete(loginUser.getId(), messageId)) {
            throw new AppException(ExceptionEnum.DATA_UPDATE_ERROR);
        }
        return Result.OK(true);
    }
}
