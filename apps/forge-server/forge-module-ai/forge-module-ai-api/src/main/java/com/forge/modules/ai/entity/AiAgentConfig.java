package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.Jackson3TypeHandler;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 全局共享的 Agent 配置。每个编码对应一份配置，由各租户的运行共同引用。
 */
@Data
@TableName(value = "ai_agent_config", autoResultMap = true)
public class AiAgentConfig {

    /** 对话、团队成员、定时触发及审批恢复使用的模式。 */
    public static final String MODE_LEGACY = "LEGACY";

    /** 由已授权业务 Java 入口发起的查询或审批写操作。 */
    public static final String MODE_BUSINESS = "BUSINESS";

    @TableId(type = IdType.AUTO)
    private Long id;

    private String agentCode;

    private String agentName;

    private String graphKey;

    /** 向导创建时固定的模板编码。空值沿用历史工具策略，普通编辑和启停不可改写此授权边界。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String creationTemplate;

    private String description;

    private String systemPrompt;

    private String userPromptTemplate;

    /** 按节点指定 modelId 或 modelType。内置通用助手的 decision.fastResponse 默认为 true，false 沿用所选模型的思考设置。 */
    private String modelBindings;

    /** 单 Agent 按顺序使用的技能版本。仅专用接口读写，普通配置更新不能覆盖并发改绑。 */
    @JsonIgnore
    @TableField(typeHandler = Jackson3TypeHandler.class, updateStrategy = FieldStrategy.NEVER)
    private List<String> skillBindings;

    /** 配置列表只显示数量，具体版本及方法正文由受限的技能接口提供。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public int getSkillCount() {
        return skillBindings == null ? 0 : skillBindings.size();
    }

    /** 执行模式，现有对话、团队和调度配置默认使用 LEGACY。 */
    private String executionMode = MODE_LEGACY;

    /** BUSINESS 模式接受的服务端调用来源，必须是非空 JSON 字符串数组。 */
    private String allowedSources;

    /** BUSINESS 模式的工具编码 JSON 数组，空值或空数组关闭全部工具。 */
    private String allowedTools;

    private Integer maxSteps;

    /** BUSINESS 模式单轮最多调用的工具数量。 */
    private Integer toolsPerStep;

    /** BUSINESS 模式从编排开始计时的模型与工具总预算，单位秒。 */
    private Integer timeoutSeconds;

    private Integer status;

    private String remark;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    private Long createBy;

    private Long updateBy;

    @TableLogic
    private Integer deleted;
}
