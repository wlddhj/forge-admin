package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.mcp.McpDirectory;
import com.forge.modules.ai.agent.mcp.McpService;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Directory;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Grant;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Outcome;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Save;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Trial;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 当前租户的在线 MCP 服务。登记、授权、业务查询分别控制，操作日志不得记录凭据和报文。 */
@RestController
@Validated
@RequestMapping("/ai/mcp/services")
@Tag(name = "MCP 服务管理")
@RequiredArgsConstructor
public class AiMcpServiceController {
    private static final String VIEW = "hasAuthority('ai:mcp:query')";
    private static final String REGISTER = VIEW + " and hasAuthority('ai:mcp:register')";
    private final McpDirectory directory;
    private final McpService service;

    /** 读取当前租户的在线服务和最近成功发现的工具。 */
    @GetMapping
    @PreAuthorize(VIEW)
    @Operation(summary = "查看在线登记服务")
    public Result<Directory> list() {
        return Result.success(directory.list());
    }

    /** 首次登记只保存凭据和基本配置，不发起出站请求。 */
    @PostMapping
    @PreAuthorize(REGISTER)
    @Operation(summary = "登记 MCP 服务")
    @OperationLog(title = "登记 MCP 服务", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> create(@Valid @RequestBody Save input) {
        directory.save(null, input);
        return Result.success();
    }

    /** 仅调整超时保留原授权，其他编辑须重新测试并授权。 */
    @PutMapping("/{id}")
    @PreAuthorize(REGISTER)
    @Operation(summary = "编辑 MCP 服务")
    @OperationLog(title = "编辑 MCP 服务", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> edit(@PathVariable @Positive long id, @Valid @RequestBody Save input) {
        directory.save(id, input);
        return Result.success();
    }

    /** 删除指定版本，保留调用审计。 */
    @DeleteMapping("/{id}")
    @PreAuthorize(REGISTER)
    @Operation(summary = "删除 MCP 服务")
    @OperationLog(title = "删除 MCP 服务", businessType = OperationLog.BusinessType.DELETE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> remove(@PathVariable @Positive long id, @RequestParam @Positive int revision) {
        directory.remove(id, revision);
        return Result.success();
    }

    /** 一次连接测试完成初始化及工具发现，不执行远端工具。 */
    @PostMapping("/{id}/probe")
    @PreAuthorize(REGISTER)
    @Operation(summary = "测试连接并发现工具")
    @OperationLog(title = "测试 MCP 连接并发现工具", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Outcome> probe(@PathVariable @Positive long id, @RequestParam @Positive int revision) {
        return Result.success(service.probe(id, revision));
    }

    /** 替换本服务的只读授权，空列表撤销。申请公开仓库免审批时默认匿名核验，仅在明确授权后复用服务令牌。 */
    @PutMapping("/{id}/grants")
    @PreAuthorize(VIEW + " and hasAuthority('ai:mcp:manage')")
    @Operation(summary = "设置 MCP 只读工具授权")
    @OperationLog(title = "设置 MCP 只读工具授权", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> grant(@PathVariable @Positive long id, @Valid @RequestBody Grant input) {
        service.grant(id, input);
        return Result.success();
    }

    /** 只接受已授权的汇总工具标识，无用户自定义远端参数。 */
    @PostMapping("/{id}/reports/{name}")
    @PreAuthorize(VIEW + " and hasAuthority('ai:mcp:report')")
    @Operation(summary = "查询租户业务汇总")
    public Result<Outcome> report(@PathVariable @Positive long id, @RequestParam @Positive int revision,
                                  @PathVariable String name) {
        return Result.success(service.report(id, revision, name));
    }

    /** 按已授权工具的本地参数约定进行一次只读试查，不保存外部参数和响应。 */
    @PostMapping("/{id}/trial")
    @PreAuthorize(VIEW + " and hasAuthority('ai:mcp:debug')")
    @Operation(summary = "试查已授权的 MCP 只读工具")
    public Result<Outcome> trial(@PathVariable @Positive long id, @Valid @RequestBody Trial input) {
        return Result.success(service.trial(id, input));
    }

    /** 查看内置演示服务的只读和被拦截工具。 */
    @GetMapping("/demo")
    @PreAuthorize(VIEW)
    @Operation(summary = "发现内置演示工具")
    public Result<List<Tool>> demoTools() {
        return Result.success(service.demoTools());
    }

    /** 只查询模拟数据，无需真实凭据，不读写在线登记。 */
    @PostMapping("/demo/{name}")
    @PreAuthorize(VIEW)
    @Operation(summary = "试用内置演示工具")
    public Result<Outcome> demo(@PathVariable String name) {
        return Result.success(service.demo(name));
    }
}
