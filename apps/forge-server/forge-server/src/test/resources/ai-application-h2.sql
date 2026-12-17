-- 应用中心集成测试使用的隔离内存表，无参数，时间精度和用户唯一键与 MySQL 一致。
CREATE TABLE ai_application_preference (
    id bigint AUTO_INCREMENT PRIMARY KEY, tenant_id bigint NOT NULL, user_id bigint NOT NULL,
    app_key varchar(100) NOT NULL, favorite_time datetime(6), visit_time datetime(6),
    create_by bigint, update_by bigint, create_time datetime, update_time datetime, deleted tinyint DEFAULT 0,
    UNIQUE (tenant_id, user_id, app_key)
);
INSERT INTO ai_agent_config(id,agent_code,agent_name,graph_key,execution_mode,status,system_prompt)
VALUES (1,'solo','同名助手','conversational-assistant','LEGACY',1,'不应出现在目录的提示词'),
       (2,'disabled','已停用','conversational-assistant','LEGACY',0,NULL),
       (3,'other','后台专用','conversational-assistant','BUSINESS',1,NULL),
       (4,'unknown','未知图','removed','LEGACY',1,NULL),
       (5,'contract-template-draft','起草','conversational-assistant','BUSINESS',1,NULL),
       (6,'contract-review','合同','conversational-assistant','BUSINESS',1,NULL),
       (7,'workflow-callback-diagnosis','诊断','conversational-assistant','BUSINESS',1,NULL),
       (8,'workflow-backlog-inspection','巡检','conversational-assistant','BUSINESS',1,NULL);
INSERT INTO ai_agent_team(id,tenant_id,team_code,team_name,status,supervisor_prompt)
VALUES (1,7,'team','同名助手',1,'主管内部指令'),(2,8,'foreign','乙方团队',1,'主管'),
       (3,7,'empty','空团队',1,'主管'),(4,7,'broken','失效团队',1,'主管'),(5,7,'off','停用团队',0,'主管');
INSERT INTO ai_agent_team_member(tenant_id,team_id,agent_id,member_role)
VALUES (7,1,1,'专家'),(8,2,1,'专家'),(7,4,2,'专家'),(7,5,1,'专家');
