package com.forge.modules.demo.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.modules.demo.config.ProjectWorkflowProperties;
import com.forge.modules.demo.dto.ProjectResponse;
import com.forge.modules.demo.dto.ProjectSubmitRequest;
import com.forge.modules.demo.entity.BizProject;
import com.forge.modules.demo.mapper.BizProjectMapper;
import com.forge.modules.demo.service.ProjectApprovalService;
import com.forge.modules.system.util.DictLabelUtils;
import com.forge.modules.workflow.dto.instance.ProcessInstanceResponse;
import com.forge.modules.workflow.dto.instance.ProcessStartRequest;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.service.WfApprovalEntryService;
import com.forge.modules.workflow.service.WfApprovalEntryService.Summary;
import com.forge.modules.workflow.service.WfProcessDefinitionService;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 项目立项服务实现 —— 业务模块接入工作流（形态A）参考实现。
 * 对接步骤说明：docs-base/modules/workflow/06.business-integration-guide.md
 *
 * @author forge-admin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProjectApprovalServiceImpl implements ProjectApprovalService {

    /**
     * businessKey 前缀：事件回写侧按此前缀识别本业务的实例
     */
    public static final String BUSINESS_KEY_PREFIX = "project:";

    private final BizProjectMapper projectMapper;
    private final WfProcessDefinitionService processDefinitionService;
    private final WfProcessInstanceService processInstanceService;
    private final ProjectWorkflowProperties properties;
    private final WfApprovalEntryService approvalEntries;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitProject(ProjectSubmitRequest request) {
        // ① 业务落库（createBy/createTime 由 MetaObjectHandler 自动填充，发起人=当前用户）
        BizProject project = new BizProject();
        project.setProjectName(request.getProjectName());
        project.setTotalAmount(request.getTotalAmount());
        project.setProjectDate(request.getProjectDate());
        project.setBidOpeningTime(request.getBidOpeningTime());
        project.setBidderCount(request.getBidderCount());
        project.setBizUser(request.getBizUser());
        project.setDeptName(request.getDeptName());
        project.setRemark(request.getRemark());
        project.setApproveStatus(BizProject.STATUS_APPROVING);
        projectMapper.insert(project);

        // ② 按 processKey 解析最新部署版本（重新部署自动跟随，无硬编码 definitionId）
        String definitionId = processDefinitionService.getLatestDefinitionIdByKey(properties.getProjectProcessKey());

        // ③ 发起流程：businessKey 是业务↔流程的唯一关联键，variables 覆盖分支条件引用的字段
        String businessKey = BUSINESS_KEY_PREFIX + project.getId();
        ProcessStartRequest startRequest = new ProcessStartRequest();
        startRequest.setProcessDefinitionId(definitionId);
        startRequest.setBusinessKey(businessKey);
        startRequest.setComment("提交立项");
        if (request.getTitle() != null && !request.getTitle().isBlank()) {
            startRequest.setTitle(request.getTitle().trim());
        }
        Map<String, Object> variables = new HashMap<>();
        variables.put("projectName", request.getProjectName());
        if (request.getTotalAmount() != null) {
            variables.put("totalAmount", request.getTotalAmount());
        }
        // 与接口一致，立项日期按日历日传递，开标时间用秒级时间戳，单位数用整数供流程条件比较。
        if (request.getProjectDate() != null) {
            variables.put("projectDate", request.getProjectDate().toString());
        }
        if (request.getBidOpeningTime() != null) {
            variables.put("bidOpeningTime", request.getBidOpeningTime().atZone(ZoneId.systemDefault()).toEpochSecond());
        }
        if (request.getBidderCount() != null) {
            variables.put("bidderCount", request.getBidderCount());
        }
        if (request.getBizUser() != null) {
            variables.put("bizUser", request.getBizUser());
        }
        if (request.getDeptName() != null) {
            variables.put("deptName", request.getDeptName());
        }
        if (request.getRemark() != null) {
            variables.put("remark", request.getRemark());
        }
        startRequest.setVariables(variables);
        ProcessInstanceResponse activeInstance = processInstanceService.startProcess(startRequest);
        BizProject update = new BizProject();
        update.setId(project.getId());
        update.setProcessInstanceId(Long.parseLong(activeInstance.getId()));
        update.setProcessNo(activeInstance.getProcessNo());
        projectMapper.updateById(update);

        log.info("项目立项已提交: projectId={}, businessKey={}, instanceId={}, processNo={}",
                project.getId(), businessKey, activeInstance.getId(), activeInstance.getProcessNo());
        return project.getId();
    }

    @Override
    public void cancelProject(Long id) {
        BizProject project = projectMapper.selectById(id);
        if (project == null) {
            throw new BusinessException(404, "立项记录不存在");
        }
        if (!BizProject.STATUS_APPROVING.equals(project.getApproveStatus())) {
            throw new BusinessException(400, "仅审批中的立项可以撤销");
        }
        Long currentUserId = SecurityHelper.getCurrentUserId();
        if (currentUserId == null || !currentUserId.equals(project.getCreateBy())) {
            throw new BusinessException(403, "只有发起人可以撤销");
        }
        if (project.getProcessInstanceId() == null) {
            throw new BusinessException(400, "该记录未关联流程实例，无法撤销");
        }
        // 委托平台撤销，终态事件按引擎状态回写 CANCELED。
        processInstanceService.cancelProcess(String.valueOf(project.getProcessInstanceId()));
        log.info("项目立项撤销已委托: projectId={}, instanceId={}", id, project.getProcessInstanceId());
    }

    @Override
    public Page<ProjectResponse> pageProjects(int pageNum, int pageSize, String projectName, String approveStatus,
                                              boolean pendingForMe) {
        boolean canView = WorkflowPermissionSupport.hasAuthority("demo:project:query")
                && WorkflowPermissionSupport.hasAuthority("workflow:instance:query");
        LambdaQueryWrapper<BizProject> query = new LambdaQueryWrapper<BizProject>()
                .like(projectName != null && !projectName.isBlank(), BizProject::getProjectName, projectName)
                .eq(approveStatus != null && !approveStatus.isBlank(), BizProject::getApproveStatus, approveStatus)
                .orderByDesc(BizProject::getId);
        if (pendingForMe) {
            // 先限制本人待办，再由业务查询应用数据权限、统计总数和分页。空集合不能退化成查全部。
            List<Long> ids = canView ? approvalEntries.pendingInstanceIds(BUSINESS_KEY_PREFIX) : List.of();
            if (ids.isEmpty()) return new Page<>(pageNum, pageSize, 0);
            query.in(BizProject::getProcessInstanceId, ids);
        }
        Page<BizProject> page = projectMapper.selectPage(new Page<>(pageNum, pageSize), query);
        Map<Long, Summary> summaries = canView ? approvalEntries.summaries(page.getRecords().stream()
                .map(BizProject::getProcessInstanceId).filter(Objects::nonNull).distinct().toList()) : Map.of();
        Page<ProjectResponse> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        // 状态 label 页级一次字典解析（resolveMap，本地缓存 O(1)），行内查 Map 免逐行查询
        Map<String, String> statusLabels = DictLabelUtils.resolveMap(ProjectResponse.STATUS_DICT_TYPE);
        result.setRecords(page.getRecords().stream()
                .map(p -> {
                    ProjectResponse response = toResponse(p, statusLabels);
                    Summary summary = p.getProcessInstanceId() == null ? null : summaries.get(p.getProcessInstanceId());
                    // 历史缺号只读补显，绑定不一致时不得展示其他单据的节点或编号。
                    if (summary != null && (BUSINESS_KEY_PREFIX + p.getId()).equals(summary.businessKey())) {
                        if (response.getProcessNo() == null || response.getProcessNo().isBlank()) {
                            response.setProcessNo(summary.processNo());
                        }
                        response.setCurrentNodeName(summary.currentNodeName());
                        response.setPendingForMe(summary.pendingForMe());
                    }
                    return response;
                })
                .toList());
        return result;
    }

    @Override
    public ProjectResponse getProject(Long id) {
        BizProject project = projectMapper.selectById(id);
        if (project == null) {
            throw new BusinessException(404, "立项记录不存在");
        }
        return toResponse(project, DictLabelUtils.resolveMap(ProjectResponse.STATUS_DICT_TYPE));
    }

    @Override
    public ProjectResponse getProjectPreview(Long id, Long instanceId) {
        // 预览用户可能没有业务菜单权限。不能只凭 URL 中的立项 ID 读取，也不能复用已解除绑定的旧实例。
        ProcessInstanceResponse instance = processInstanceService.getInstanceById(instanceId.toString());
        if (instance == null || !(BUSINESS_KEY_PREFIX + id).equals(instance.getBusinessKey())) {
            throw new BusinessException(404, "立项记录不存在");
        }
        ProjectResponse detail = getProject(id);
        if (!instanceId.equals(detail.getProcessInstanceId())) {
            throw new BusinessException(404, "立项记录不存在");
        }
        detail.setCancelable(false);
        return detail;
    }

    /**
     * 实体 → 响应：状态 label 走字典映射，未命中（字典未配置/新码值）回退码值本身
     */
    private ProjectResponse toResponse(BizProject project, Map<String, String> statusLabels) {
        ProjectResponse response = ProjectResponse.from(project, SecurityHelper.getCurrentUserId());
        String status = project.getApproveStatus();
        response.setApproveStatusName(status == null ? null : statusLabels.getOrDefault(status, status));
        return response;
    }
}
