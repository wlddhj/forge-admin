package com.forge.modules.contract.dto;

import com.forge.modules.contract.entity.CtTemplate;
import com.forge.modules.contract.entity.CtTemplateVersion;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 合同模板 DTO 集（Request/Response 内聚一处，字段量小不分文件）
 *
 * @author forge-admin
 */
public class TemplateDtos {

    private TemplateDtos() {
    }

    /** 新建模板（基础信息，状态=草稿，内容随首版保存产生） */
    @Data
    public static class CreateRequest {
        @Schema(description = "合同分类ID（须为启用叶子节点）", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "合同分类不能为空")
        private Long categoryId;

        @Schema(description = "模板名称", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "模板名称不能为空")
        @Size(max = 100, message = "模板名称最长 100 字")
        private String name;

        @Schema(description = "纸张 A4/A5/LETTER/LEGAL/CUSTOM")
        private String paperSize;

        @Schema(description = "自定义纸宽 mm（CUSTOM 时必填）")
        private java.math.BigDecimal customWidthMm;

        @Schema(description = "自定义纸高 mm（CUSTOM 时必填）")
        private java.math.BigDecimal customHeightMm;

        @Schema(description = "纸张方向 PORTRAIT/LANDSCAPE，缺省纵向")
        private String paperOrientation;

        @Schema(description = "页边距档位 NARROW/NORMAL/WIDE，缺省正常")
        private String marginPreset;

        @Size(max = 500, message = "备注最长 500 字")
        private String remark;
    }

    /** 对已授权分类生成预览，需求最长 1500 字。 */
    public record AiDraftRequest(
            @NotNull(message = "合同分类不能为空") Long categoryId,
            @NotBlank(message = "请填写起草需求") @Size(max = 1500, message = "起草需求最长 1500 字") String requirements) {}

    /** 在现有模板中起草正文，分类由服务端按模板读取，起草需求最长 1500 字。 */
    public record AiEditorDraftRequest(
            @NotBlank(message = "请填写起草需求") @Size(max = 1500, message = "起草需求最长 1500 字") String requirements) {}

    /** 在选定分类中按 4 至 10 章起草，起草需求最长 1500 字。 */
    public record AiLongDraftRequest(
            @NotNull(message = "合同分类不能为空") Long categoryId,
            @NotBlank(message = "请填写起草需求") @Size(max = 1500, message = "起草需求最长 1500 字") String requirements,
            @NotNull(message = "请填写章节数") @Min(4) @Max(10) Integer chapterCount) {}

    /** 在现有模板中按 4 至 10 章起草，分类由服务端读取，起草需求最长 1500 字。 */
    public record AiEditorLongDraftRequest(
            @NotBlank(message = "请填写起草需求") @Size(max = 1500, message = "起草需求最长 1500 字") String requirements,
            @NotNull(message = "请填写章节数") @Min(4) @Max(10) Integer chapterCount) {}

    /** 可直接载入合同模板编辑器的名称、正文和变量定义。 */
    public record DraftPreview(String name, String contentHtml, List<FieldDef> fieldDefs) {}

    /** 生成状态和审计运行 ID。仅在通过验收时返回 draft。 */
    public record AiDraftResponse(Long runId, String status, DraftPreview draft) {}

    /** 分章起草的进度或终态消息。全部章节合并后才返回 draft，失败时可附对应的 Agent 运行 ID。 */
    public record AiLongDraftEvent(String stage, int completedChapters, int totalChapters, String message,
                                   DraftPreview draft, Long runId) {}

    /** 分章任务列表项。模板 ID 为空表示新模板，createTime 由管理端接口序列化为毫秒时间戳。 */
    public record AiDraftTaskResponse(Long id, Long templateId, Long categoryId, String name, String status,
                                      int completedChapters, int chapterCount, String message, Long runId,
                                      LocalDateTime createTime) {}

    /** 用户确认后的模板及首版内容，模板与首版须一起保存。 */
    public record CreateWithVersionRequest(
            @NotNull(message = "模板信息不能为空") @Valid CreateRequest template,
            @NotNull(message = "首版内容不能为空") @Valid VersionSaveRequest version) {}

    /** 修改模板基础信息 */
    @Data
    public static class UpdateRequest {
        @NotNull(message = "模板ID不能为空")
        private Long id;

        @NotNull(message = "合同分类不能为空")
        private Long categoryId;

        @NotBlank(message = "模板名称不能为空")
        @Size(max = 100, message = "模板名称最长 100 字")
        private String name;

        private String paperSize;
        private java.math.BigDecimal customWidthMm;
        private java.math.BigDecimal customHeightMm;
        private String paperOrientation;
        private String marginPreset;

        @Size(max = 500, message = "备注最长 500 字")
        private String remark;
    }

    /** 仅改纸张配置（编辑器内调整纸张/方向/边距） */
    @Data
    public static class PaperUpdateRequest {
        @NotNull(message = "模板ID不能为空")
        private Long id;

        @NotBlank(message = "纸张不能为空")
        private String paperSize;

        private java.math.BigDecimal customWidthMm;
        private java.math.BigDecimal customHeightMm;

        private String paperOrientation;

        private String marginPreset;
    }

    /** 启用/停用 */
    @Data
    public static class StatusRequest {
        @NotNull(message = "模板ID不能为空")
        private Long id;

        /** 目标状态，仅允许 1 启用 / 2 停用 */
        @NotNull(message = "目标状态不能为空")
        private Integer status;
    }

    /** 保存新版本（content + 字段定义 + 变更说明，版本号服务端自增）。
     *  templateId 由 Controller 从路径参数注入，body 不传，故不参与校验 */
    @Data
    public static class VersionSaveRequest {
        private Long templateId;

        @Schema(description = "模板内容 HTML（编辑器序列化）", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "模板内容不能为空")
        private String contentHtml;

        @Schema(description = "变量定义（与内容芯片一致的完整性校验在服务端）")
        private List<FieldDef> fieldDefs;

        @Size(max = 500, message = "变更说明最长 500 字")
        private String changeLog;
    }

    /** 修正当前版本字段定义（仅属性：label/type/required/options；被合同引用的版本禁改）。
     *  versionId 由 Controller 从路径参数注入，body 不传，故不参与校验 */
    @Data
    public static class FieldDefsUpdateRequest {
        private Long versionId;

        @NotNull(message = "字段定义不能为空")
        private List<FieldDef> fieldDefs;
    }

    /** 模板列表/详情响应 */
    @Data
    public static class TemplateResponse {
        private Long id;
        private Long categoryId;
        /** 装配：分类名称/编码（ct_category） */
        private String categoryName;
        private String categoryCode;
        private String name;
        private Long currentVersionId;
        private Integer currentVersionNo;
        private Integer status;
        private String paperSize;
        private String paperOrientation;
        private String marginPreset;
        private java.math.BigDecimal customWidthMm;
        private java.math.BigDecimal customHeightMm;
        private String remark;
        private Long createBy;
        private LocalDateTime createTime;
        private LocalDateTime updateTime;

        public static TemplateResponse from(CtTemplate t) {
            TemplateResponse r = new TemplateResponse();
            r.setId(t.getId());
            r.setCategoryId(t.getCategoryId());
            r.setName(t.getName());
            r.setCurrentVersionId(t.getCurrentVersionId());
            r.setStatus(t.getStatus());
            r.setPaperSize(t.getPaperSize());
            r.setPaperOrientation(t.getPaperOrientation());
            r.setMarginPreset(t.getMarginPreset());
            r.setCustomWidthMm(t.getCustomWidthMm());
            r.setCustomHeightMm(t.getCustomHeightMm());
            r.setRemark(t.getRemark());
            r.setCreateBy(t.getCreateBy());
            r.setCreateTime(t.getCreateTime());
            r.setUpdateTime(t.getUpdateTime());
            return r;
        }
    }

    /** 版本响应（列表不含 content，详情含） */
    @Data
    public static class VersionResponse {
        private Long id;
        private Long templateId;
        private Integer versionNo;
        private String contentHtml;
        private List<FieldDef> fieldDefs;
        private String changeLog;
        private Long createBy;
        private LocalDateTime createTime;

        public static VersionResponse from(CtTemplateVersion v, boolean withContent) {
            VersionResponse r = new VersionResponse();
            r.setId(v.getId());
            r.setTemplateId(v.getTemplateId());
            r.setVersionNo(v.getVersionNo());
            if (withContent) {
                r.setContentHtml(v.getContentHtml());
            }
            r.setChangeLog(v.getChangeLog());
            r.setCreateBy(v.getCreateBy());
            r.setCreateTime(v.getCreateTime());
            return r;
        }
    }

    /** 启用模板下拉（合同新建用，仅 id/名称/分类/当前版本/纸张） */
    @Data
    public static class BriefResponse {
        private Long id;
        private Long categoryId;
        /** 装配：分类名称/编码（ct_category） */
        private String categoryName;
        private String categoryCode;
        private String name;
        private Long currentVersionId;
        private String paperSize;
        private String paperOrientation;
        private String marginPreset;
        private java.math.BigDecimal customWidthMm;
        private java.math.BigDecimal customHeightMm;

        public static BriefResponse from(CtTemplate t) {
            BriefResponse r = new BriefResponse();
            r.setId(t.getId());
            r.setCategoryId(t.getCategoryId());
            r.setName(t.getName());
            r.setCurrentVersionId(t.getCurrentVersionId());
            r.setPaperSize(t.getPaperSize());
            r.setPaperOrientation(t.getPaperOrientation());
            r.setMarginPreset(t.getMarginPreset());
            r.setCustomWidthMm(t.getCustomWidthMm());
            r.setCustomHeightMm(t.getCustomHeightMm());
            return r;
        }
    }
}
