package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.modules.ai.enums.DocumentStatus;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 文档实体
 */
@Data
@TableName("ai_document")
public class AiDocument {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 租户ID(多租户部署由拦截器注入,单租户默认 1) */
    private Long tenantId;


    private Long attachmentId;  // 新增：关联附件ID

    private String fileName;    // 保留：文件名用于显示

    private String content;

    private String summary;

    private String modelName;

    /** 解析状态，取值见 {@link DocumentStatus}，仅已完成的文档允许绑定到个人知识库。 */
    private Integer status;

    private String errorMessage;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Integer deleted;
}