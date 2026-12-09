package com.forge.modules.contract.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 用户发起的合同模板分章起草任务，保存进度和可恢复检查点。 */
@Data
@TableName("ct_template_draft_task")
public class CtTemplateDraftTask {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    /** 发起人也是任务的查看人。 */
    private Long userId;
    /** 为空表示起草新模板。 */
    private Long templateId;
    private Long categoryId;
    private String categoryName;
    /** 现有模板名称，发起时记录，用于起草上下文及任务列表。 */
    private String templateName;
    private String requirements;
    private Integer chapterCount;
    private Integer completedChapters;
    /** QUEUED、RUNNING、SUCCEEDED 或 FAILED。 */
    private String status;
    /** 可在起草任务列表展示的阶段说明。 */
    private String message;
    /** 失败时可追踪到 AI 单轮运行。 */
    private Long runId;
    /** 同一用户、租户和范围仅保留一个进行中任务，任务终结时释放。 */
    private String activeKey;
    /** 防止已失去租约的工作线程覆盖新执行者的结果。 */
    private String leaseToken;
    private LocalDateTime leaseExpireTime;
    /** 已验收的目录和连续章节，仅执行器使用。 */
    private String checkpointJson;
    /** 已合并的预览，与实际保存的模板版本相互独立。 */
    private String draftJson;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
