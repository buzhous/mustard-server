package org.jeecg.modules.app.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;
import org.jeecg.modules.app.entity.SensitiveWord;

import java.util.Date;

/**
 * @Description: tbl_sensitive_word
 * @Version: V1.0
 */
public interface SensitiveWordMapper extends BaseMapper<SensitiveWord> {

    /**
     * 词表最近更新时间（含删除无法感知，故删除操作由 admin 侧主动 forceRefresh 兜底）
     */
    @Select("SELECT MAX(update_time) FROM tbl_sensitive_word")
    Date selectMaxUpdateTime();
}
