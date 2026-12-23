package com.forge.modules.workflow.dto.instance;

import lombok.Data;
import org.dromara.core.trans.vo.TransPojo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 流程实例响应
 *
 * @author forge-admin
 */
@Data
public class ProcessInstanceResponse implements TransPojo {

    /**
     * 流程实例ID
     */
    private String id;

    /**
     * 流程定义ID
     */
    private String processDefinitionId;

    /**
     * 流程定义名称
     */
    private String processDefinitionName;

    /**
     * 流程定义Key
     */
    private String processDefinitionKey;

    /**
     * 业务Key
     */
    private String businessKey;

    /**
     * 分类ID
     */
    private Long categoryId;

    /**
     * 分类名称
     */
    private String categoryName;

    /**
     * 开始时间
     */
    private LocalDateTime startTime;

    /**
     * 结束时间
     */
    private LocalDateTime endTime;

    /**
     * 耗时（毫秒）
     */
    private Long durationInMillis;

    /**
     * 发起人ID
     */
    private String startUserId;

    /**
     * 发起人名称
     */
    private String startUserName;

    /**
     * 流程编号
     */
    private String processNo;

    /** 当前实例绑定版本的表单类型，20 为业务表单，历史版本无扩展时为空。 */
    private Integer formType;

    /** 流程表单 ID，表单内容仍由表单查询权限控制。 */
    private Long formId;

    /**
     * 当前节点名称
     */
    private String currentActivityName;

    /**
     * 当前节点受理人名称列表
     */
    private List<String> currentAssigneeNames;

    /**
     * 当前节点候选人名称列表（未分配处理人时）
     */
    private List<String> currentCandidateNames;

    /**
     * 挂起状态（1激活 2挂起）
     */
    private Integer suspensionState;

    /**
     * 删除原因
     */
    private String deleteReason;

    /**
     * 流程优先级（0-普通, 1-高优先级）
     */
    private Integer priority;

    /**
     * 优先级名称
     */
    private String priorityName;

    /**
     * 紧急程度（0 常规 1 重要不紧急 2 紧急不重要 3 紧急且重要）
     */
    private Integer urgent;

    /**
     * 流程标题（发起时按模型标题规则生成，存实例变量 __title；空则前端回退流程名称）
     */
    private String instanceTitle;

}
