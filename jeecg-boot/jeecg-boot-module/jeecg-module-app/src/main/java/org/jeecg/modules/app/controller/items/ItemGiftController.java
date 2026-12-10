package org.jeecg.modules.app.controller.items;

import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftListVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftReceiveVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftReqVO;
import org.jeecg.modules.app.bean.vo.gift.ItemGiftRspVO;
import org.jeecg.modules.app.bean.vo.gift.ReceiveGiftReqVO;
import org.jeecg.modules.app.bean.vo.login.UserInfoVO;
import org.jeecg.modules.app.entity.ItemGift;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.service.IAppUserService;
import org.jeecg.modules.app.service.IItemGiftService;
import org.jeecg.modules.app.utils.AppAuthUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Tag(name = "物品赠送")
@RestController
@RequestMapping("/app/gift")
public class ItemGiftController {

    @Autowired
    private IItemGiftService itemGiftService;

    @Autowired
    private IAppUserService userService;

    @Operation(summary = "查找用户")
    @GetMapping(value = "/findUsers")
    public Result<List<UserInfoVO>> square(@RequestParam(required = false) String username) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        // 查找用户：仅返回用户名、头像、昵称，避免泄露手机号等隐私字段
        List<AppUser> list = userService.findUserListByUsername(username);
        List<UserInfoVO> listUsers = new ArrayList<>();
        if (CollectionUtil.isNotEmpty(list)) {
            for (AppUser user : list) {
                UserInfoVO userVO = new UserInfoVO();
                userVO.setId(user.getId());
                userVO.setUsername(user.getUsername());
                userVO.setNickname(user.getNickname());
                userVO.setAvatar(user.getAvatar());
                listUsers.add(userVO);
            }
        }
        return Result.OK(listUsers);
    }

    @Operation(summary = "创建赠送")
    @PostMapping(value = "/create")
    public Result<ItemGiftRspVO> createGift(@RequestBody ItemGiftReqVO reqVO) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        // 诊断日志：核对「操作失败，物品不存在」时 App 实际传入的 itemId 归属（临时排查，定位后移除）
        log.info("[gift-create] uid={} itemId={} receiver={} giftType={} quantity={}",
                loginUser.getId(), reqVO.getItemId(), reqVO.getReceiverUserId(),
                reqVO.getGiftType(), reqVO.getQuantity());
        ItemGiftRspVO result = itemGiftService.createGift(reqVO, loginUser.getId());
        return Result.OK(result);
    }

    @Operation(summary = "响应赠送（免确认改造：仅支持拒绝，指定赠送待领取可拒，整单退回）")
    @PostMapping(value = "/respond")
    public Result<Map<String, Object>> respondGift(@RequestParam String giftId,
                                                   @RequestParam String action) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(itemGiftService.respondGift(giftId, action, loginUser.getId()));
    }

    @Operation(summary = "批量响应赠送（免确认改造：仅支持拒绝，逐条独立处理，上限20）")
    @PostMapping(value = "/batchRespond")
    public Result<List<Map<String, Object>>> batchRespond(@RequestBody List<String> giftIds,
                                                          @RequestParam String action) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(itemGiftService.batchRespond(giftIds, action, loginUser.getId()));
    }

    @Operation(summary = "接收码查询（扫用户二维码后展示公开信息与接收开关状态）")
    @GetMapping(value = "/receiver/query")
    public Result<Map<String, Object>> receiverQuery(@RequestParam String userId) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(itemGiftService.queryReceiverProfile(userId));
    }

    @Operation(summary = "待领取赠送数（收件箱角标：指定好友赠送创建即待领取）")
    @GetMapping(value = "/pendingCount")
    public Result<Long> pendingCount() {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(itemGiftService.countPendingReceive(loginUser.getId()));
    }

    @Operation(summary = "领取赠送")
    @PostMapping(value = "/receive")
    public Result<Map<String, Object>> receiveGift(@RequestBody ReceiveGiftReqVO reqVO) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        Map<String, Object> result = itemGiftService.receiveGift(reqVO, loginUser.getId());
        return Result.OK(result);
    }

    @Operation(summary = "撤回赠送")
    @PostMapping(value = "/cancel")
    public Result<Boolean> cancelGift(@RequestParam String giftId) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        boolean result = itemGiftService.cancelGift(giftId, loginUser.getId());
        return Result.OK(result);
    }

    @Operation(summary = "已领撤回（撤回全部已领取数量，赠出方按原实例合并）")
    @PostMapping(value = "/revokeReceived")
    public Result<Map<String, Object>> revokeReceived(@RequestParam String giftId) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(itemGiftService.revokeReceived(giftId, loginUser.getId()));
    }

    @Operation(summary = "收回退回物（拒绝/过期/赠送失败统一退回通道：托管物转回赠送人资产，幂等）")
    @PostMapping(value = "/claim-return")
    public Result<Map<String, Object>> claimReturn(@RequestParam String giftId) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(itemGiftService.claimReturn(giftId, loginUser.getId()));
    }

    @Operation(summary = "赠送记录列表（待领取聚合 type=2&status=0；退回待收回聚合 type=1&returnStatus=1 配合 status=4/6/7）")
    @GetMapping(value = "/list")
    public Result<Page<ItemGiftListVO>> list(@RequestParam(defaultValue = "1") Integer pageNo,
                                             @RequestParam(defaultValue = "10") Integer pageSize,
                                             @RequestParam(defaultValue = "1") Integer type,
                                             @RequestParam(required = false) Integer status,
                                             @RequestParam(required = false) Integer returnStatus) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        Page<ItemGift> page = new Page<>(pageNo, pageSize);
        Page<ItemGiftListVO> result =
                itemGiftService.queryGiftList(page, loginUser.getId(), type, status, returnStatus);
        return Result.OK(result);
    }

    @Operation(summary = "赠送领取明细（多人领取记录）")
    @GetMapping(value = "/receivers")
    public Result<List<ItemGiftReceiveVO>> receivers(@RequestParam String giftId) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(itemGiftService.queryGiftReceivers(giftId));
    }

    @Operation(summary = "赠送详情")
    @GetMapping(value = "/detail")
    public Result<ItemGiftListVO> detail(@RequestParam String giftId) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            throw new AppException(ExceptionEnum.USER_INFO_NOT_EXIST);
        }
        return Result.OK(itemGiftService.queryGiftDetail(giftId, loginUser.getId()));
    }

    @Operation(summary = "通过兑换码查询赠送")
    @GetMapping(value = "/queryByCode")
    public Result<ItemGift> queryByCode(@RequestParam String giftCode) {
        ItemGift itemGift = itemGiftService.getGiftByCode(giftCode);
        if (ObjectUtil.isEmpty(itemGift)) {
            throw new AppException(ExceptionEnum.GIFT_NOT_EXIST);
        }
        return Result.OK(itemGift);
    }

}