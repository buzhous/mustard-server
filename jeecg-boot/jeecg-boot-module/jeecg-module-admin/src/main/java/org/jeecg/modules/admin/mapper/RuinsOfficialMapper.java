package org.jeecg.modules.admin.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * 官方物品 Mapper（后台运营管理-官方物品管理：建档 + 丢弃殷墟/收回/删除，直接落库）：
 * 官方物品 = 殷墟官方账号（tbl_user.username = ruins_official，种子 SQL 创建）名下
 * tbl_item_info / tbl_item_sync / tbl_item_user_inventory 三表；
 * 丢弃殷墟 = 写入 tbl_item_ruins（status=0 待拾取，官方免审 audit_status=1 自动过审）。
 */
public interface RuinsOfficialMapper {

    /** 殷墟官方账号 userId（不存在返回 null，提示先执行种子 SQL） */
    @Select("SELECT id FROM tbl_user WHERE username = 'ruins_official' AND is_del = 0 LIMIT 1")
    String findOfficialUserId();

    @Insert("INSERT INTO tbl_item_info "
            + "(id, create_time, update_time, user_id, station_id, station_type, ori_id, name, icon, quantity, "
            + " level, category, price, description, sort, status, source, attributes, tags, fields, extend_data) "
            + "VALUES (#{id}, NOW(), NOW(), #{userId}, '', 1, #{oriId}, #{name}, #{icon}, 1, "
            + " #{level}, '', #{price}, #{description}, 0, 1, 'admin', NULL, #{tags}, #{fields}, '{\"notes\":[]}')")
    int insertItemInfo(@Param("id") String id,
                       @Param("userId") String userId,
                       @Param("oriId") String oriId,
                       @Param("name") String name,
                       @Param("icon") String icon,
                       @Param("level") Integer level,
                       @Param("price") java.math.BigDecimal price,
                       @Param("description") String description,
                       @Param("tags") String tags,
                       @Param("fields") String fields);

    @Insert("INSERT INTO tbl_item_sync "
            + "(id, create_time, update_time, user_id, ori_id, item_id, inventory_id, category_id, "
            + " name, icon, quantity, level, price, description, sort, status, fields, extend_data, attributes, tags, version, sync_status) "
            + "VALUES (#{id}, NOW(), NOW(), #{userId}, #{oriId}, #{itemId}, #{inventoryId}, '', "
            + " #{name}, #{icon}, 1, #{level}, #{price}, #{description}, 0, 1, #{fields}, '{\"notes\":[]}', NULL, #{tags}, 1, 1)")
    int insertItemSync(@Param("id") String id,
                       @Param("userId") String userId,
                       @Param("oriId") String oriId,
                       @Param("itemId") String itemId,
                       @Param("inventoryId") String inventoryId,
                       @Param("name") String name,
                       @Param("icon") String icon,
                       @Param("level") Integer level,
                       @Param("price") java.math.BigDecimal price,
                       @Param("description") String description,
                       @Param("tags") String tags,
                       @Param("fields") String fields);

    @Insert("INSERT INTO tbl_item_user_inventory "
            + "(id, create_time, update_time, get_time, user_id, item_id, quantity, status, is_sync, is_drop) "
            + "VALUES (#{id}, NOW(), NOW(), NOW(), #{userId}, #{itemId}, 1, 1, 1, 0)")
    int insertInventory(@Param("id") String id,
                        @Param("userId") String userId,
                        @Param("itemId") String itemId);

    /** 官方物品分页（含丢弃状态/拾取统计：在殷墟=存在 status=0 的殷墟记录；支持名称/等级/丢弃状态过滤） */
    @Select("<script>"
            + "SELECT i.id AS itemId, i.ori_id AS oriId, i.name, i.icon AS cover, i.level, i.quantity, "
            + " i.price, i.description, i.tags, i.fields, i.create_time AS createTime, "
            + " (SELECT COUNT(*) FROM tbl_item_ruins r WHERE r.ori_id = i.ori_id AND r.status = 0) AS activeShelfCount, "
            + " (SELECT COUNT(*) FROM tbl_item_ruins r WHERE r.ori_id = i.ori_id AND r.status = 1) AS pickedCount "
            + "FROM tbl_item_info i WHERE i.user_id = #{userId} AND i.status = 1 "
            + "<if test='keyword != null and keyword != \"\"'> AND i.name LIKE CONCAT('%', #{keyword}, '%')</if>"
            + "<if test='level != null'> AND i.level = #{level}</if>"
            + "<if test='shelfStatus != null and shelfStatus == 1'> AND EXISTS (SELECT 1 FROM tbl_item_ruins r WHERE r.ori_id = i.ori_id AND r.status = 0)</if>"
            + "<if test='shelfStatus != null and shelfStatus == 0'> AND NOT EXISTS (SELECT 1 FROM tbl_item_ruins r WHERE r.ori_id = i.ori_id AND r.status = 0)</if>"
            + " ORDER BY i.create_time DESC LIMIT #{offset}, #{size}"
            + "</script>")
    List<Map<String, Object>> listLibrary(@Param("userId") String userId,
                                          @Param("keyword") String keyword,
                                          @Param("level") Integer level,
                                          @Param("shelfStatus") Integer shelfStatus,
                                          @Param("offset") int offset,
                                          @Param("size") int size);

    @Select("<script>"
            + "SELECT COUNT(*) FROM tbl_item_info i WHERE i.user_id = #{userId} AND i.status = 1 "
            + "<if test='keyword != null and keyword != \"\"'> AND i.name LIKE CONCAT('%', #{keyword}, '%')</if>"
            + "<if test='level != null'> AND i.level = #{level}</if>"
            + "<if test='shelfStatus != null and shelfStatus == 1'> AND EXISTS (SELECT 1 FROM tbl_item_ruins r WHERE r.ori_id = i.ori_id AND r.status = 0)</if>"
            + "<if test='shelfStatus != null and shelfStatus == 0'> AND NOT EXISTS (SELECT 1 FROM tbl_item_ruins r WHERE r.ori_id = i.ori_id AND r.status = 0)</if>"
            + "</script>")
    long countLibrary(@Param("userId") String userId,
                      @Param("keyword") String keyword,
                      @Param("level") Integer level,
                      @Param("shelfStatus") Integer shelfStatus);

    /** 官方物品详情（上架/下架/删除前校验取数） */
    @Select("SELECT id, ori_id AS oriId, name, icon, level, quantity, price, description, fields, tags, extend_data "
            + "FROM tbl_item_info WHERE id = #{itemId} AND user_id = #{userId} AND status = 1 LIMIT 1")
    Map<String, Object> selectLibraryItem(@Param("itemId") String itemId, @Param("userId") String userId);

    /** 丢弃殷墟：写入待拾取记录（官方免审，audit_status=1 自动过审；定位来自建档 fields 元素18，null=不参与附近） */
    @Insert("INSERT INTO tbl_item_ruins "
            + "(id, create_time, update_time, ori_id, item_id, category_id, name, icon, quantity, level, price, "
            + " description, sort, user_id, pickup_user, pickup_time, status, audit_status, audit_hit_words, audit_time, "
            + " fields, extend_data, attributes, tags, latitude, longitude) "
            + "VALUES (#{id}, NOW(), NOW(), #{oriId}, #{itemId}, '', #{name}, #{icon}, #{quantity}, #{level}, #{price}, "
            + " #{description}, 0, #{userId}, NULL, NULL, 0, 1, NULL, NOW(), "
            + " #{fields}, #{extendData}, NULL, #{tags}, #{latitude}, #{longitude})")
    int insertRuinsShelf(@Param("id") String id,
                         @Param("oriId") String oriId,
                         @Param("itemId") String itemId,
                         @Param("userId") String userId,
                         @Param("name") String name,
                         @Param("icon") String icon,
                         @Param("quantity") Integer quantity,
                         @Param("level") Integer level,
                         @Param("price") java.math.BigDecimal price,
                         @Param("description") String description,
                         @Param("fields") String fields,
                         @Param("extendData") String extendData,
                         @Param("tags") String tags,
                         @Param("latitude") java.math.BigDecimal latitude,
                         @Param("longitude") java.math.BigDecimal longitude);

    /** 同一官方物品是否已存在待拾取记录（ori_id 贯穿拾取链路不变） */
    @Select("SELECT COUNT(*) FROM tbl_item_ruins WHERE ori_id = #{oriId} AND status = 0")
    long countActiveShelf(@Param("oriId") String oriId);

    /** 编辑同步：官方物品主档（tbl_item_info） */
    @Update("UPDATE tbl_item_info SET update_time = NOW(), name = #{name}, icon = #{icon}, level = #{level}, "
            + " price = #{price}, description = #{description}, tags = #{tags}, fields = #{fields} "
            + " WHERE user_id = #{userId} AND id = #{itemId} AND status = 1")
    int updateItemInfo(@Param("userId") String userId,
                       @Param("itemId") String itemId,
                       @Param("name") String name,
                       @Param("icon") String icon,
                       @Param("level") Integer level,
                       @Param("price") java.math.BigDecimal price,
                       @Param("description") String description,
                       @Param("tags") String tags,
                       @Param("fields") String fields);

    /** 编辑同步：官方账号物品同步行（tbl_item_sync） */

    @Update("UPDATE tbl_item_sync SET update_time = NOW(), name = #{name}, icon = #{icon}, level = #{level}, "
            + " price = #{price}, description = #{description}, tags = #{tags}, fields = #{fields} "
            + " WHERE user_id = #{userId} AND item_id = #{itemId}")
    int updateItemSync(@Param("userId") String userId,
                       @Param("itemId") String itemId,
                       @Param("name") String name,
                       @Param("icon") String icon,
                       @Param("level") Integer level,
                       @Param("price") java.math.BigDecimal price,
                       @Param("description") String description,
                       @Param("tags") String tags,
                       @Param("fields") String fields);

    /** 编辑同步：在殷墟待拾取记录（广场展示随编辑更新；定位可被清空=不再参与附近） */
    @Update("UPDATE tbl_item_ruins SET update_time = NOW(), name = #{name}, icon = #{icon}, level = #{level}, "
            + " price = #{price}, description = #{description}, tags = #{tags}, fields = #{fields}, "
            + " latitude = #{latitude}, longitude = #{longitude} "
            + " WHERE ori_id = #{oriId} AND status = 0")
    int updateRuinsActive(@Param("oriId") String oriId,
                          @Param("name") String name,
                          @Param("icon") String icon,
                          @Param("level") Integer level,
                          @Param("price") java.math.BigDecimal price,
                          @Param("description") String description,
                          @Param("tags") String tags,
                          @Param("fields") String fields,
                          @Param("latitude") java.math.BigDecimal latitude,
                          @Param("longitude") java.math.BigDecimal longitude);

    /** 下架：在架记录置已下架（status=4），返回影响行数 */
    @Update("UPDATE tbl_item_ruins SET status = 4, update_time = NOW() WHERE ori_id = #{oriId} AND status = 0")
    int offShelfByOriId(@Param("oriId") String oriId);

    @Delete("DELETE FROM tbl_item_info WHERE id = #{itemId} AND user_id = #{userId}")
    int deleteItemInfo(@Param("itemId") String itemId, @Param("userId") String userId);

    @Delete("DELETE FROM tbl_item_user_inventory WHERE item_id = #{itemId} AND user_id = #{userId}")
    int deleteInventory(@Param("itemId") String itemId, @Param("userId") String userId);

    @Delete("DELETE FROM tbl_item_sync WHERE item_id = #{itemId} AND user_id = #{userId}")
    int deleteItemSync(@Param("itemId") String itemId, @Param("userId") String userId);
}
