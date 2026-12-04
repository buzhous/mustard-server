package org.jeecg.modules.admin.controller.ruins;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.system.base.controller.JeecgController;
import org.jeecg.common.system.query.QueryGenerator;
import org.jeecg.modules.app.entity.SensitiveWord;
import org.jeecg.modules.app.service.ISensitiveWordService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 敏感词管理（殷墟丢弃审核词库维护）
 */
@Slf4j
@RestController
@RequestMapping("/sensitive/word")
@Tag(name = "敏感词管理")
public class SensitiveWordAdminController extends JeecgController<SensitiveWord, ISensitiveWordService> {

    @Autowired
    private ISensitiveWordService sensitiveWordService;

    @Operation(summary = "敏感词分页列表查询")
    @GetMapping(value = "/list")
    public Result<?> queryPageList(SensitiveWord sensitiveWord,
                                   @RequestParam(name = "pageNo", defaultValue = "1") Integer pageNo,
                                   @RequestParam(name = "pageSize", defaultValue = "10") Integer pageSize,
                                   HttpServletRequest req) {
        QueryWrapper<SensitiveWord> queryWrapper = QueryGenerator.initQueryWrapper(sensitiveWord, req.getParameterMap());
        Page<SensitiveWord> page = new Page<>(pageNo, pageSize);
        IPage<SensitiveWord> pageList = sensitiveWordService.page(page, queryWrapper);
        return Result.ok(pageList);
    }

    @Operation(summary = "新增敏感词（成功后刷新 DFA 缓存）")
    @PostMapping(value = "/add")
    public Result<?> add(@RequestBody SensitiveWord sensitiveWord) {
        Result<?> check = validate(sensitiveWord);
        if (check != null) {
            return check;
        }
        String word = sensitiveWord.getWord().trim();
        if (sensitiveWordService.count(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<SensitiveWord>()
                .eq(SensitiveWord::getWord, word)) > 0) {
            return Result.error("敏感词已存在：" + word);
        }
        Date now = new Date();
        sensitiveWord.setId(null);
        sensitiveWord.setWord(word);
        if (sensitiveWord.getStatus() == null) {
            sensitiveWord.setStatus(1);
        }
        sensitiveWord.setCreateTime(now);
        sensitiveWord.setUpdateTime(now);
        sensitiveWordService.save(sensitiveWord);
        sensitiveWordService.forceRefresh();
        return Result.ok("添加成功！");
    }

    @Operation(summary = "编辑敏感词（成功后刷新 DFA 缓存）")
    @PutMapping(value = "/edit")
    public Result<?> edit(@RequestBody SensitiveWord sensitiveWord) {
        if (!StringUtils.hasText(sensitiveWord.getId())) {
            return Result.error("缺少主键 id");
        }
        Result<?> check = validate(sensitiveWord);
        if (check != null) {
            return check;
        }
        String word = sensitiveWord.getWord().trim();
        if (sensitiveWordService.count(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<SensitiveWord>()
                .eq(SensitiveWord::getWord, word)
                .ne(SensitiveWord::getId, sensitiveWord.getId())) > 0) {
            return Result.error("敏感词已存在：" + word);
        }
        sensitiveWord.setWord(word);
        sensitiveWord.setUpdateTime(new Date());
        sensitiveWordService.updateById(sensitiveWord);
        sensitiveWordService.forceRefresh();
        return Result.ok("编辑成功!");
    }

    @Operation(summary = "删除敏感词（成功后刷新 DFA 缓存）")
    @DeleteMapping(value = "/delete")
    public Result<?> delete(@RequestParam(name = "id") String id) {
        sensitiveWordService.removeById(id);
        sensitiveWordService.forceRefresh();
        return Result.ok("删除成功!");
    }

    @Operation(summary = "批量删除敏感词（成功后刷新 DFA 缓存）")
    @DeleteMapping(value = "/deleteBatch")
    public Result<?> deleteBatch(@RequestParam(name = "ids") String ids) {
        List<String> idList = splitIds(ids);
        if (idList.isEmpty()) {
            return Result.error("请选择要删除的数据");
        }
        sensitiveWordService.removeByIds(idList);
        sensitiveWordService.forceRefresh();
        return Result.ok("批量删除成功!");
    }

    @Operation(summary = "手动刷新词库 DFA 缓存")
    @PutMapping(value = "/refreshCache")
    public Result<?> refreshCache() {
        sensitiveWordService.forceRefresh();
        return Result.ok("词库缓存已刷新");
    }

    private Result<?> validate(SensitiveWord sensitiveWord) {
        if (!StringUtils.hasText(sensitiveWord.getWord())) {
            return Result.error("请填写敏感词");
        }
        if (sensitiveWord.getWord().trim().length() > 64) {
            return Result.error("敏感词长度不能超过 64 个字符");
        }
        return null;
    }

    private List<String> splitIds(String ids) {
        if (!StringUtils.hasText(ids)) {
            return Collections.emptyList();
        }
        return Arrays.stream(ids.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .collect(Collectors.toList());
    }
}
