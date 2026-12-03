package org.jeecg.modules.app.service.impl;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSON;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.util.RedisUtil;
import org.jeecg.modules.app.entity.FieldElement;
import org.jeecg.modules.app.mapper.FieldElementMapper;
import org.jeecg.modules.app.service.IBaseFieldService;
import org.jeecg.modules.app.utils.FieldContentRuleValidator;
import org.jeecg.modules.app.utils.FieldRuleSnapshot;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 字段字典独立基础服务实现：
 * Redis 双键缓存（内容键 + 版本键，TTL 365 天），读路径优先缓存、Redis 异常降级直查 DB，
 * 写路径（saveElement / toggleStatus）事务落库后 refreshCacheAndRenew 同步刷新缓存并续期。
 */
@Slf4j
@Service
public class BaseFieldServiceImpl implements IBaseFieldService, ApplicationRunner {

    public static final String PLATFORM_IOS = "ios";
    public static final String PLATFORM_ANDROID = "android";

    /** 缓存内容键：字典全量 JSON */
    private static final String CACHE_KEY_ELEMENTS = "mustard:base:field:elements";
    /** 缓存版本键：字典版本号 */
    private static final String CACHE_KEY_VERSION = "mustard:base:field:version";
    /** 缓存有效期：365 天（秒） */
    private static final long CACHE_TTL_SECONDS = 365L * 24 * 60 * 60;
    /** 必填三要素：1 图标 / 2 名称 / 3 类别 */
    private static final Set<Integer> REQUIRED_ELEMENTS = Set.of(1, 2, 3);
    /** 字段标识：英文驼峰 */
    private static final Pattern FIELD_KEY_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9]*$");
    /** 新增字段自动分配的起始编号（组件定稿 27 个：1~22、27、29、30、32、33，23 起重新可用） */
    private static final int EXTENSION_ELEMENT_BASE = 23;
    /** sensitivity 合法词表（口径与 MipComponentRegistry 一致） */
    private static final Set<String> SENSITIVITY_LEVELS = Set.of("public", "private", "restricted");

    @Autowired
    private FieldElementMapper fieldElementMapper;

    @Autowired
    private RedisUtil redisUtil;

    @Override
    public List<FieldElement> getActiveFields(String platform) {
        if (!PLATFORM_IOS.equals(platform) && !PLATFORM_ANDROID.equals(platform)) {
            throw new IllegalArgumentException("platform 仅支持 ios / android");
        }
        List<FieldElement> all = getAllFields();
        return all.stream()
                .filter(f -> f.getStatus() != null && f.getStatus() == 1)
                .filter(f -> PLATFORM_IOS.equals(platform)
                        ? (f.getIosFlag() != null && f.getIosFlag() == 1)
                        : (f.getAndroidFlag() != null && f.getAndroidFlag() == 1))
                .toList();
    }

    @Override
    public List<FieldElement> getAllFields() {
        try {
            Object cached = redisUtil.get(CACHE_KEY_ELEMENTS);
            if (cached != null) {
                return JSON.parseArray(cached.toString(), FieldElement.class);
            }
        } catch (Exception e) {
            log.warn("[fieldElement] 读缓存失败，降级直查 DB：{}", e.getMessage());
        }
        List<FieldElement> all = loadFromDb();
        tryRebuildCacheQuietly(all);
        return all;
    }

    @Override
    public FieldElement getById(String id) {
        return fieldElementMapper.selectById(id);
    }

    @Override
    public String getVersion() {
        // 版本 = 字典内容哈希（SHA-256 前 16 位）：内容不变则版本不变（端零流量）；
        // Redis 丢失由内容即时重建（内容键+版本键一起恢复），不存在版本回退导致端永不更新
        try {
            Object cached = redisUtil.get(CACHE_KEY_VERSION);
            if (cached != null && !cached.toString().isBlank()) {
                return cached.toString();
            }
        } catch (Exception e) {
            log.warn("[fieldElement] 读版本缓存失败：{}", e.getMessage());
        }
        // 缓存缺失：getAllFields 内部已重建内容键，这里由同一份内容计算哈希恢复版本键
        String version = computeContentVersion(getAllFields());
        try {
            redisUtil.set(CACHE_KEY_VERSION, version, CACHE_TTL_SECONDS);
        } catch (Exception e) {
            log.warn("[fieldElement] 版本重建写缓存失败：{}", e.getMessage());
        }
        return version;
    }

    @Override
    public boolean isElementActive(Integer element) {
        if (element == null) {
            return false;
        }
        return getAllFields().stream()
                .anyMatch(f -> element.equals(f.getElement()) && f.getStatus() != null && f.getStatus() == 1);
    }

    @Override
    public FieldElement saveElement(FieldElement input) {
        // 基础校验
        if (input == null || StrUtil.isBlank(input.getName())) {
            throw new IllegalArgumentException("字段名称不能为空");
        }
        if (StrUtil.isBlank(input.getFieldKey()) || !FIELD_KEY_PATTERN.matcher(input.getFieldKey().trim()).matches()) {
            throw new IllegalArgumentException("字段标识必须为英文驼峰（字母开头，仅含字母数字）");
        }
        if (input.getSensitivity() != null && !SENSITIVITY_LEVELS.contains(input.getSensitivity().trim())) {
            throw new IllegalArgumentException("敏感级仅支持 public / private / restricted");
        }
        // 规则入表校验：content_rule 槽位/类型/约束键词表 + 数值范围，attributes 仅校验 JSON object（fail-fast）
        FieldContentRuleValidator.validate(input.getElement(), input.getContentRule(), input.getAttributes());
        input.setName(input.getName().trim());
        input.setFieldKey(input.getFieldKey().trim());
        if (input.getSensitivity() != null) {
            input.setSensitivity(input.getSensitivity().trim());
        }

        if (StrUtil.isBlank(input.getId())) {
            // 新增
            if (input.getElement() == null) {
                // 扩展编号自动顺延分配（当前最大编号 +1）
                input.setElement(maxElement() + 1);
            } else {
                if (input.getElement() <= 0) {
                    throw new IllegalArgumentException("组件编号必须为正整数");
                }
                if (countByElement(input.getElement(), null) > 0) {
                    throw new IllegalArgumentException("组件编号 " + input.getElement() + " 已被占用");
                }
            }
            if (countByFieldKey(input.getFieldKey(), null) > 0) {
                throw new IllegalArgumentException("字段标识 " + input.getFieldKey() + " 已存在");
            }
            lockRequiredThree(input);
            if (input.getStatus() == null) {
                input.setStatus(1);
            }
            if (input.getSensitivity() == null) {
                input.setSensitivity("private");
            }
            if (input.getVisible() == null) {
                input.setVisible(1);
            }
            if (input.getSort() == null) {
                input.setSort(input.getElement());
            }
            if (input.getAndroidFlag() == null) {
                input.setAndroidFlag(1);
            }
            if (input.getIosFlag() == null) {
                input.setIosFlag(1);
            }
            fieldElementMapper.insert(input);
        } else {
            // 编辑：组件编号锁定不可改，必填三要素锁定必填属性
            FieldElement exist = fieldElementMapper.selectById(input.getId());
            if (exist == null) {
                throw new IllegalArgumentException("未找到对应字段");
            }
            input.setElement(exist.getElement());
            lockRequiredThree(input);
            if (countByFieldKey(input.getFieldKey(), input.getId()) > 0) {
                throw new IllegalArgumentException("字段标识 " + input.getFieldKey() + " 已存在");
            }
            fieldElementMapper.updateById(input);
        }
        refreshCacheAndRenew();
        return input;
    }

    @Override
    public void toggleStatus(String id, Integer status) {
        if (StrUtil.isBlank(id) || status == null || (status != 0 && status != 1)) {
            throw new IllegalArgumentException("参数错误");
        }
        FieldElement update = new FieldElement();
        update.setId(id);
        update.setStatus(status);
        int rows = fieldElementMapper.updateById(update);
        if (rows == 0) {
            throw new IllegalArgumentException("未找到对应字段");
        }
        refreshCacheAndRenew();
    }

    @Override
    public void refreshCacheAndRenew() {
        List<FieldElement> all = loadFromDb();
        // 版本 = 内容哈希：内容不变则版本不变（App 零拉取）；Redis 丢失后由内容重建，
        // 版本一致（替代原 Redis 自增 int——清空重置会小于端本地版本，导致端永不更新）
        String version = computeContentVersion(all);
        try {
            redisUtil.set(CACHE_KEY_ELEMENTS, JSON.toJSONString(all), CACHE_TTL_SECONDS);
            redisUtil.set(CACHE_KEY_VERSION, version, CACHE_TTL_SECONDS);
            log.info("[fieldElement] 缓存已刷新，共 {} 条，版本 {}，TTL 续期 365 天", all.size(), version);
        } catch (Exception e) {
            // Redis 异常不影响主流程：DB 已更新，下次读缓存缺失自动降级直查 DB 重建
            log.error("[fieldElement] 刷新缓存失败（DB 已更新，降级为下次读时重建）：{}", e.getMessage());
        }
    }

    /**
     * 启动对账：SQL 迁移直接改库不会走 saveElement 写路径，Redis 缓存（内容键+版本键
     * TTL 365 天）仍持旧字典与旧版本，App 永远不会重拉（如 V3.9.7_16 element 14 改名「图文」）。
     * 启动时比对 DB 与缓存字典，不一致则以 DB 为准刷新缓存并更新版本（内容哈希）触发 App 全量重拉；
     * 一致则不动版本。Redis 异常忽略——读路径有降级重建兜底
     */
    @Override
    public void run(ApplicationArguments args) {
        try {
            List<FieldElement> dbElements = loadFromDb();
            // 规则体检复用保存校验器：SQL 迁移直改库不经 saveElement，启动时全量复核 content_rule/attributes，
            // 违规仅告警不阻断启动（读路径/写路径各自兜底）
            for (FieldElement f : dbElements) {
                try {
                    FieldContentRuleValidator.validate(f.getElement(), f.getContentRule(), f.getAttributes());
                } catch (IllegalArgumentException e) {
                    log.error("[fieldElement] 启动对账发现组件 {} 规则违规：{}", f.getElement(), e.getMessage());
                }
            }
            Object cached = null;
            try {
                cached = redisUtil.get(CACHE_KEY_ELEMENTS);
            } catch (Exception ignored) {
            }
            if (cached == null || !JSON.toJSONString(dbElements).equals(cached.toString())) {
                refreshCacheAndRenew();
            }
        } catch (Exception e) {
            log.warn("[fieldElement] 启动对账失败（忽略，读路径有降级重建）：{}", e.getMessage());
        }
    }

    // ==================== 内部方法 ====================

    private List<FieldElement> loadFromDb() {
        List<FieldElement> list = fieldElementMapper.selectList(
                new QueryWrapper<FieldElement>().orderByAsc("sort").orderByAsc("element"));
        List<FieldElement> result = list == null ? Collections.emptyList() : list;
        // 规则快照原子替换：MIP 视图/校验/内容提取等静态工具经 FieldRuleSnapshot 读表
        FieldRuleSnapshot.refresh(result);
        return result;
    }

    private void tryRebuildCacheQuietly(List<FieldElement> all) {
        try {
            redisUtil.set(CACHE_KEY_ELEMENTS, JSON.toJSONString(all), CACHE_TTL_SECONDS);
        } catch (Exception e) {
            log.warn("[fieldElement] 重建缓存失败：{}", e.getMessage());
        }
    }

    /**
     * 字典内容哈希（SHA-256 前 16 位 hex）：
     * 内容不变 → 版本不变（端比对相等零拉取）；内容变化 → 版必变化（碰撞概率可忽略）；
     * 无状态可重建，Redis 丢失后由同一份内容恢复出相同版本
     */
    private String computeContentVersion(List<FieldElement> elements) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    JSON.toJSONString(elements).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return hex.substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            // JVM 必带 SHA-256，理论不可达
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private int maxElement() {
        QueryWrapper<FieldElement> qw = new QueryWrapper<>();
        qw.select("IFNULL(MAX(element), 0)");
        List<Object> objs = fieldElementMapper.selectObjs(qw);
        if (objs.isEmpty() || objs.get(0) == null) {
            return 0;
        }
        return ((Number) objs.get(0)).intValue();
    }

    private long countByElement(Integer element, String excludeId) {
        QueryWrapper<FieldElement> qw = new QueryWrapper<>();
        qw.eq("element", element);
        if (excludeId != null) {
            qw.ne("id", excludeId);
        }
        return fieldElementMapper.selectCount(qw);
    }

    private long countByFieldKey(String fieldKey, String excludeId) {
        QueryWrapper<FieldElement> qw = new QueryWrapper<>();
        qw.eq("field_key", fieldKey);
        if (excludeId != null) {
            qw.ne("id", excludeId);
        }
        return fieldElementMapper.selectCount(qw);
    }

    private void lockRequiredThree(FieldElement input) {
        if (input.getElement() != null && REQUIRED_ELEMENTS.contains(input.getElement())) {
            input.setIsRequired(1);
        }
    }
}
