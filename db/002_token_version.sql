-- 医院门诊预约挂号系统 · 鉴权改造：用户 token 版本号（可重复执行）
-- 用法：mysql -uroot -p --default-character-set=utf8mb4 -D order < db/002_token_version.sql
--
-- 背景：改成 JWT 后 token 是签发即脱离服务端的状态，要让"改密/禁用/删除"能即时
--       收回旧 token，必须有一个服务端可控的版本号：JWT 里带 ver，每次请求与库中
--       a_user.token_version 比对，不一致即 401。
--       落库而不是只放 Redis，是为了避免 Redis 被清空后版本回 0、旧 token 复活。

SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'a_user'
      AND column_name = 'token_version'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE `a_user` ADD COLUMN `token_version` int NOT NULL DEFAULT 0 COMMENT ''token版本号，改密/禁用时+1''',
    'SELECT ''token_version 已存在，跳过'' AS msg');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 自检：应能看到 token_version 列，默认值 0
SELECT column_name, column_type, column_default, is_nullable
FROM information_schema.columns
WHERE table_schema = DATABASE()
  AND table_name = 'a_user'
  AND column_name = 'token_version';
