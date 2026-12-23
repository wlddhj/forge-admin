-- 补齐项目立项已绑定实例的审批编号及终态完成时间。无参数，执行前选择已安装 demo 和工作流的目标库。
-- 仅更新 demo_biz_project 的缺失字段，覆盖库内各租户，不修改实例、业务状态或已有值。可重复执行。
-- 实例 ID、租户、完整业务键和审批状态必须一致。编号冲突、来源为空及无法确认的记录留给人工核对。
UPDATE demo_biz_project p
JOIN flw_his_instance h
  ON h.id = p.process_instance_id
 AND CAST(h.tenant_id AS BINARY) = CAST(p.tenant_id AS BINARY)
 AND CAST(h.business_key AS BINARY) = CAST(CONCAT('project:', p.id) AS BINARY)
SET p.process_no = CASE WHEN NULLIF(TRIM(p.process_no), '') IS NULL THEN h.instance_no ELSE p.process_no END,
    p.approve_time = CASE WHEN p.approve_time IS NULL AND h.end_time IS NOT NULL THEN h.end_time ELSE p.approve_time END
WHERE NULLIF(TRIM(h.instance_no), '') IS NOT NULL
  AND (NULLIF(TRIM(p.process_no), '') IS NULL OR CAST(p.process_no AS BINARY) = CAST(h.instance_no AS BINARY))
  AND (NULLIF(TRIM(p.process_no), '') IS NULL OR (p.approve_time IS NULL AND h.end_time IS NOT NULL))
  AND (
      (p.approve_status = 'APPROVING' AND h.instance_state = 0 AND h.end_time IS NULL)
      OR (h.end_time IS NOT NULL AND (
          (p.approve_status = 'APPROVED' AND h.instance_state IN (1, 4, 6))
          OR (p.approve_status = 'REJECTED' AND h.instance_state IN (2, 7))
          OR (p.approve_status = 'CANCELED' AND h.instance_state IN (3, 5))
      ))
  );
