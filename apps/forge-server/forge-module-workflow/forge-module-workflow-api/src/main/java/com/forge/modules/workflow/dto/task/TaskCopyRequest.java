package com.forge.modules.workflow.dto.task;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class TaskCopyRequest {

    /** 来自业务单据时传入绑定键，额外校验本人当前审批资格；原工作流入口留空。 */
    private String approvalBusinessKey;

    private String taskId;

    @NotEmpty(message = "抄送用户列表不能为空")
    private List<Long> copyUserIds;

    private String reason;
}
