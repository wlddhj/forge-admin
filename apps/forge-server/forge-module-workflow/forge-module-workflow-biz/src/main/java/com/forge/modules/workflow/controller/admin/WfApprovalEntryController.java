package com.forge.modules.workflow.controller.admin;

import com.forge.common.response.Result;
import com.forge.modules.workflow.dto.instance.ApprovalEntryResponse;
import com.forge.modules.workflow.service.WfApprovalEntryService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 业务单据进入工作流的只读入口，办理操作沿用任务接口。 */
@RestController
@RequestMapping("/workflow/instance")
@RequiredArgsConstructor
public class WfApprovalEntryController {
    private final WfApprovalEntryService entries;

    /** 查询本人当前可办理的任务，businessKey 用于比对列表中的单据，不接受指定用户或租户。 */
    @Operation(summary = "查询业务单据审批入口")
    @GetMapping("/{id}/approval-entry")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<ApprovalEntryResponse> getEntry(@PathVariable Long id,
                                                 @RequestParam(required = false) String businessKey) {
        return Result.success(entries.resolve(id, businessKey));
    }
}
