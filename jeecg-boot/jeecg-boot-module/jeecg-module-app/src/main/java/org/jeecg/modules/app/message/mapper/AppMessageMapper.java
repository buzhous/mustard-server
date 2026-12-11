package org.jeecg.modules.app.message.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.jeecg.modules.app.message.entity.AppMessageEntity;

/**
 * App 消息中心 Mapper（内置通用方法即可覆盖全部查询，无需 XML）
 */
@Mapper
public interface AppMessageMapper extends BaseMapper<AppMessageEntity> {
}
