-- ========================================
-- 业务示例插件 forge-module-demo（项目立项接入工作流示例，已插件化）
-- 全新安装用；存量库请依次执行 upgrade-20261029-project-example.sql 与 upgrade-20261113-plugin-module.sql
-- 已有立项表通过 upgrade-20261223-project-fields.sql 补齐立项日期、开标时间和参标单位数。
-- 对接文档：docs-base/modules/workflow/06.business-integration-guide.md
-- ========================================

-- 菜单不再手工初始化：启动时插件注册 Runner 按 DemoPluginDescriptor 幂等导入
-- sys_menu（plugin_code='demo' 标记归属），并自动授予内置超管角色；
-- 租户可见性 = 租户套餐勾选 ∩ 该租户插件已启用（License 闸）。

-- 项目立项业务表
CREATE TABLE `demo_biz_project` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `project_name` VARCHAR(128) NOT NULL COMMENT '项目名称',
    `total_amount` DECIMAL(14,2) DEFAULT NULL COMMENT '项目金额',
    `project_date` DATE DEFAULT NULL COMMENT '立项日期',
    `bid_opening_time` DATETIME DEFAULT NULL COMMENT '开标时间',
    `bidder_count` INT DEFAULT NULL COMMENT '参标单位数（非负整数）',
    `biz_user` VARCHAR(64) DEFAULT NULL COMMENT '责任人',
    `dept_name` VARCHAR(64) DEFAULT NULL COMMENT '责任部门',
    `remark` VARCHAR(500) DEFAULT NULL COMMENT '备注',
    `process_instance_id` BIGINT DEFAULT NULL COMMENT '流程实例ID（businessKey=project:{id} 发起后回写）',
    `process_no` VARCHAR(64) DEFAULT NULL COMMENT '流程编号（发起回写）',
    `approve_status` VARCHAR(20) NOT NULL DEFAULT 'APPROVING' COMMENT '审批状态 APPROVING/APPROVED/REJECTED/CANCELED（仅由工作流事件回写）',
    `approve_time` DATETIME DEFAULT NULL COMMENT '审批完成时间（终态事件回写）',
    `tenant_id` BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID（多租户拦截器自动隔离）',
    `create_by` BIGINT DEFAULT NULL COMMENT '创建人（发起人）',
    `create_time` DATETIME DEFAULT NULL COMMENT '创建时间',
    `update_time` DATETIME DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_status` (`approve_status`),
    KEY `idx_create_time` (`create_time`),
    KEY `idx_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='项目立项表（业务示例插件）';

-- 立项状态字典。系统基础表初始化后执行，沿用存量升级脚本的类型和数据 ID。
INSERT IGNORE INTO `sys_dict_type` (`id`, `dict_name`, `dict_type`, `status`, `is_system`, `remark`) VALUES
(227, '项目立项状态', 'demo_project_status', 1, 1, 'demo 项目立项审批状态（demo_biz_project.approve_status）');

INSERT IGNORE INTO `sys_dict_data` (`id`, `dict_type`, `dict_label`, `dict_value`, `dict_sort`, `status`, `list_class`) VALUES
(2262, 'demo_project_status', '审批中', 'APPROVING', 1, 1, 'primary'),
(2263, 'demo_project_status', '已通过', 'APPROVED',  2, 1, 'success'),
(2264, 'demo_project_status', '已驳回', 'REJECTED',  3, 1, 'danger'),
(2265, 'demo_project_status', '已撤销', 'CANCELED',  4, 1, 'warning');
