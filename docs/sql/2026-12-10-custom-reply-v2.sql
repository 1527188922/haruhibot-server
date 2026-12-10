-- =============================================================================
-- 自定义回复 v2 上线脚本（SQLite）
--
-- 变更点：
--   1. cq_type 语义改为等价 MessageHolderTypeEnum，仅支持 text/image/video/record；
--      代码侧 cq_type 为空时按 text 处理，所以下面的回填**不是必须的**，只用于把数据写干净
--   2. 新增 at_bot_mode：触发时对 @机器人 的要求
--        required  —— 必须 @机器人 才能触发（默认）
--        optional  —— @ 与不 @ 都能触发
--        forbidden —— 一定不能 @机器人，@了机器人就不触发
--
-- 执行建议：at_bot_mode 由程序启动时自动补列并默认 required，
--          因此本脚本可以不执行；需要规范存量数据时再按需执行第 2 节。
-- 执行前请备份 t_custom_reply
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. 新增 at_bot_mode
-- 程序启动时会自动补这一列（存在则跳过），手工执行仅用于不方便重启的场景。
-- 注意：SQLite 的 ADD COLUMN 不支持 IF NOT EXISTS，重复执行会报 duplicate column name
-- -----------------------------------------------------------------------------
ALTER TABLE `t_custom_reply` ADD COLUMN `at_bot_mode` TEXT NOT NULL DEFAULT 'required';

-- 存量数据由 DEFAULT 自动填充为 'required'，等价于旧行为（群里必须 @机器人）
SELECT `at_bot_mode`, COUNT(1) AS `cnt` FROM `t_custom_reply` GROUP BY `at_bot_mode`;

-- -----------------------------------------------------------------------------
-- 2. 回填文本类型的 cq_type（可选，仅用于把存量数据写规范）
-- 代码里 cq_type 为空等价 text，不执行也不影响功能；
-- 旧逻辑 is_text = 1 时 cq_type 是被忽略的，所以这里直接覆盖
-- -----------------------------------------------------------------------------
UPDATE `t_custom_reply` SET `cq_type` = 'text' WHERE `is_text` = 1;

-- 一致性校验：回填后不应再出现 cq_type 为空的数据
SELECT `id`, `regex`, `is_text`, `cq_type`, `deleted`
FROM `t_custom_reply`
WHERE `cq_type` IS NULL OR TRIM(`cq_type`) = '';

-- 类型分布：确认只剩 text/image/video/record，其余类型新版本不会发送
SELECT `cq_type`, COUNT(1) AS `cnt`
FROM `t_custom_reply`
GROUP BY `cq_type`
ORDER BY `cnt` DESC;

-- =============================================================================
-- 常用数据维护示例（按需执行，勿整体执行）
-- =============================================================================
-- 把某条回复改成「不 @ 也能触发」
-- UPDATE `t_custom_reply` SET `at_bot_mode` = 'optional' WHERE `id` = 1;
-- 把某条回复改成「@了机器人就不触发」
-- UPDATE `t_custom_reply` SET `at_bot_mode` = 'forbidden' WHERE `id` = 2;
