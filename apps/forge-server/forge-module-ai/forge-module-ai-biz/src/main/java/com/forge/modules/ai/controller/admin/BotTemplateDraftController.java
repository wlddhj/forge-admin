package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.bot.BotTemplateDraftService;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts.Page;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts.Save;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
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

/** 租户模板草稿与本人岗位分别授权。管理草稿不授予创建、执行或投递岗位的权限。 */
@Tag(name = "租户岗位模板草稿")
@RestController
@Validated
@RequestMapping("/ai/automation/template-drafts")
@RequiredArgsConstructor
public class BotTemplateDraftController {
    private static final String READ = "hasAuthority('ai:automation:query') and hasAuthority('ai:bot:query')"
            + " and hasAuthority('ai:bot-template:query')";
    private static final String EDIT = READ + " and hasAuthority('ai:bot-template:edit')";
    private final BotTemplateDraftService service;

    /** 返回当前生效的数据来源及按更新时间倒序的草稿摘要，名称按字面子串查询。 */
    @GetMapping
    @PreAuthorize(READ)
    @Operation(summary = "查询本租户岗位模板草稿")
    public ResponseEntity<Result<Page>> list(@RequestParam(defaultValue = "") @Size(max = 80) String keyword,
                                              @RequestParam(defaultValue = "1") @Min(1) int pageNum,
                                              @RequestParam(defaultValue = "20") @Min(1) @Max(1000) int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Result.success(service.list(keyword, pageNum, pageSize)));
    }

    /** 仅在查看、编辑或复制时获取正文与修订号，不缓存跨租户复用。 */
    @GetMapping("/{id}")
    @PreAuthorize(READ)
    @Operation(summary = "读取岗位模板草稿")
    public ResponseEntity<Result<Save>> detail(@PathVariable @Positive long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(service.detail(id)));
    }

    /** 新建与复制均产生独立草稿，只返回新编号，不发布。 */
    @PostMapping
    @PreAuthorize(EDIT)
    @Operation(summary = "新增岗位模板草稿")
    @OperationLog(title = "新增岗位模板草稿", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> create(@Valid @RequestBody Save input) {
        return Result.success(service.save(null, input));
    }

    /** 使用读取时的修订号覆盖本租户草稿，失效时要求重新核对。 */
    @PutMapping("/{id}")
    @PreAuthorize(EDIT)
    @Operation(summary = "修改岗位模板草稿")
    @OperationLog(title = "修改岗位模板草稿", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> edit(@PathVariable @Positive long id, @Valid @RequestBody Save input) {
        return Result.success(service.save(id, input));
    }

    /** 按已确认的修订号软删除单份草稿，内置模板不属于此资源。 */
    @DeleteMapping("/{id}")
    @PreAuthorize(READ + " and hasAuthority('ai:bot-template:delete')")
    @Operation(summary = "删除岗位模板草稿")
    @OperationLog(title = "删除岗位模板草稿", businessType = OperationLog.BusinessType.DELETE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> remove(@PathVariable @Positive long id, @RequestParam @Positive int revision) {
        service.remove(id, revision);
        return Result.success();
    }
}
