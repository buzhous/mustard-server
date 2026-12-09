package org.jeecg.modules.app.sync.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.jeecg.modules.app.sync.core.entity.ItemState;

/**
 * 当前状态表 Mapper。selectByItemIdForUpdate 是同物品 op 串行化的核心：
 * 事务内 SELECT ... FOR UPDATE 行锁，并发同物品 op（及业务动作直写）在此排队
 */
public interface ItemStateMapper extends BaseMapper<ItemState> {

    @Select("SELECT * FROM tbl_item_state WHERE item_id = #{itemId} FOR UPDATE")
    ItemState selectByItemIdForUpdate(@Param("itemId") String itemId);
}
