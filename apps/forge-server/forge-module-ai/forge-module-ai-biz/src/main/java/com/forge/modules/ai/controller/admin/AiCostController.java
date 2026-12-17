package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.cost.CostLedger;
import com.forge.modules.ai.cost.CostReports;
import com.forge.modules.ai.dto.cost.Cost.Bills;
import com.forge.modules.ai.dto.cost.Cost.Board;
import com.forge.modules.ai.dto.cost.Cost.Filter;
import com.forge.modules.ai.dto.cost.Cost.Policy;
import com.forge.modules.ai.dto.cost.Cost.Resolve;
import com.forge.modules.ai.dto.cost.Cost.Summary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/** 分离个人账单、租户治理和平台汇总，核对依据只保存在租户账本。 */
@Tag(name = "AI 成本与预算")
@RestController
@RequestMapping("/ai/cost")
@RequiredArgsConstructor
public class AiCostController {
    private final CostReports reports;
    private final CostLedger ledger;

    /** 个人入口不会返回他人账单及核对人员的备注。 */
    @GetMapping("/mine")
    @Operation(summary = "查询我的调用账单")
    @PreAuthorize("hasAuthority('ai:cost:query')")
    public Result<Bills> mine(@Valid Filter filter) {
        return Result.success(reports.mine(filter));
    }

    /** 租户入口包含当前租户系统任务。 */
    @GetMapping("/tenant")
    @Operation(summary = "查询当前租户调用账单")
    @PreAuthorize("hasAuthority('ai:cost:tenant')")
    public Result<Bills> tenant(@Valid Filter filter) {
        return Result.success(reports.tenant(filter));
    }

    /** 平台账号和平台汇总权限缺一不可，按租户编号游标每次最多一百条。 */
    @GetMapping("/platform")
    @Operation(summary = "查询按租户聚合的月度用量")
    @PreAuthorize("hasAuthority('ai:cost:platform')")
    public Result<List<Summary>> platform(@RequestParam LocalDate month, @RequestParam(defaultValue = "0") long after) {
        return Result.success(reports.platform(month, after));
    }

    /** 当前账期的总预算和模型预算。 */
    @GetMapping("/board")
    @Operation(summary = "查看租户本月额度与预警")
    @PreAuthorize("hasAuthority('ai:cost:tenant')")
    public Result<List<Board>> board() {
        return Result.success(reports.board());
    }

    /** 编辑立即生效，下一自然月沿用。 */
    @PostMapping("/budget")
    @Operation(summary = "设置月预算或取消限制")
    @PreAuthorize("hasAuthority('ai:cost:tenant') and hasAuthority('ai:cost:budget')")
    @OperationLog(title = "设置 AI 月预算", businessType = OperationLog.BusinessType.UPDATE)
    public Result<Void> budget(@Valid @RequestBody Policy form) {
        ledger.configure(form);
        return Result.success();
    }

    /** 人工确认供应商金额，禁止重复结算。 */
    @PostMapping("/{id}/resolve")
    @Operation(summary = "核对待确认的模型账单")
    @PreAuthorize("hasAuthority('ai:cost:tenant') and hasAuthority('ai:cost:resolve')")
    @OperationLog(title = "核对 AI 账单", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> resolve(@PathVariable long id, @Valid @RequestBody Resolve form) {
        ledger.resolve(id, form);
        return Result.success();
    }
}
