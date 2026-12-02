-- 物品同步表时间字段毫秒化：消除「毫秒水位 vs 秒级 update_time」精度差导致的同秒变更漏拉
-- 背景：客户端增量水位取自服务端 serverTime（Java 毫秒），而 tbl_item_sync.update_time 为
-- datetime（秒精度截断）。同一秒内「先拉取（推进水位至 T.xxx）后变更（列值截断为 T）」时
-- gt(update_time, T.xxx) 永远为假——该设备热会话期间永久漏拉该变更（删除/丢弃墓碑、编辑均受影响），
-- 仅靠冷启动 digest 对账兜底。
-- 方案：update_time/create_time 升级 datetime(3)，水位与列值同为毫秒口径，gt 语义在毫秒域成立；
-- ON UPDATE CURRENT_TIMESTAMP(3) 保证 MyBatis-Plus 未显式赋值 update_time 的写路径自动毫秒刷新。
-- 配套代码：ItemSyncMapper.markDestroyedIfNot / clearDestroyedContent 显式 NOW() → NOW(3)。
-- 存量行毫秒位补齐为 0，无需数据回填；本地与云端共库，一条 DDL 双端生效。

ALTER TABLE `tbl_item_sync`
  MODIFY COLUMN `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  MODIFY COLUMN `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '修改时间';
