package com.forge.modules.workflow.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.framework.web.annotation.RateLimiter;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.workflow.service.WfFormAssistService;
import com.forge.modules.workflow.service.WfFormAssistService.Preview;
import com.forge.modules.workflow.service.WfFormAssistService.Request;
import com.forge.modules.workflow.service.WfFormAssistService.Selection;
import com.forge.modules.workflow.service.WfFormAssistService.Settings;
import com.forge.modules.workflow.service.WfFormAssistService.Update;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 现有流程的智能填表入口，沿用流程查询、表单读取和各自的操作权限。 */
@Tag(name = "流程智能填表")
@RestController
@RequestMapping("/workflow/process-definition/{id}/form-assist")
@RequiredArgsConstructor
public class WfFormAssistController {
    private static final String READ = "hasAuthority('workflow:process:query') and hasAuthority('workflow:form:query')";
    private static final String EDIT = READ + " and hasAuthority('workflow:process:edit')";
    private static final String START = READ + " and hasAuthority('workflow:instance:start')";
    private final WfFormAssistService service;
    private final BusinessAiEntryPolicy businessAi;

    /** 返回可开放的字段及当前版本，读取不调用模型。 */
    @GetMapping
    @Operation(summary = "查看流程填表范围")
    @PreAuthorize(EDIT)
    public Result<Settings> settings(@PathVariable long id) {
        businessAi.requireEnabled();
        return Result.success(service.settings(id));
    }

    /** 保存当前部署的授权，传入空字段列表即停用。 */
    @PutMapping
    @Operation(summary = "配置流程填表范围")
    @PreAuthorize(EDIT)
    @OperationLog(title = "流程智能填表", businessType = OperationLog.BusinessType.GRANT, isSaveRequestData = false)
    public Result<Void> configure(@PathVariable long id, @Valid @RequestBody Update update) {
        businessAi.requireEnabled();
        service.configure(id, update);
        return Result.success();
    }

    /** 显式请求才计量，申请原文和建议不进入操作日志。 */
    @PostMapping("/suggest")
    @Operation(summary = "提取流程表单建议")
    @PreAuthorize(START)
    @RateLimiter(keyType = RateLimiter.KeyType.USER, keyPrefix = "workflow:form-assist:suggest", count = 6)
    public Result<Preview> suggest(@PathVariable long id, @Valid @RequestBody Request request) {
        businessAi.requireEnabled();
        return Result.success(service.suggest(id, request));
    }

    /** 独立包裹字段字典，避免 total 等自定义字段被客户端当作分页元数据处理。 */
    public record Checked(Map<String, Object> values) {}

    /** 应用所选字段前重新鉴权，返回类型化控件值，不发起流程。 */
    @PostMapping("/check")
    @Operation(summary = "核验选中的填表建议")
    @PreAuthorize(START)
    public Result<Checked> check(@PathVariable long id, @Valid @RequestBody Selection selection) {
        businessAi.requireEnabled();
        return Result.success(new Checked(service.check(id, selection)));
    }
}
