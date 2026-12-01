-- 新增“挂号记录”菜单（仅管理员可见）
-- 挂在：预约挂号(1474279208996966400) -> 预约挂号(1474279286738391041) 之下，与“预约挂号/我的挂号”同级
-- 幂等：重复执行不会产生重复记录

SET NAMES utf8mb4;

INSERT INTO `a_permission`
(`id`, `create_by`, `create_time`, `del_flag`, `update_by`, `update_time`,
 `description`, `name`, `parent_id`, `type`, `sort_order`, `component`, `path`,
 `title`, `icon`, `level`, `button_type`, `status`, `show_always`)
SELECT 1650000000000000001, 'admin', '2026-12-01 10:00:00', 0, 'admin', '2026-12-01 10:00:00',
       '管理员查看全部患者挂号记录', 'orderRecord', 1474279286738391041, 0, 3.00,
       'doctor/order/index', 'orderRecord', '挂号记录', 'md-list-box', 2, NULL, 0, NULL
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `a_permission` WHERE `id` = 1650000000000000001);

INSERT INTO `a_role_permission`
(`id`, `create_by`, `create_time`, `del_flag`, `update_by`, `update_time`, `permission_id`, `role_id`)
SELECT 1650000000000000002, 'admin', '2026-12-01 10:00:00', 0, 'admin', '2026-12-01 10:00:00',
       1650000000000000001, 496138616573952
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `a_role_permission`
    WHERE `role_id` = 496138616573952 AND `permission_id` = 1650000000000000001
);
