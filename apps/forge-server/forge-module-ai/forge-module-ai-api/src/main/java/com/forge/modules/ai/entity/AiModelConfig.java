package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.forge.framework.mybatis.handler.EncryptTypeHandler;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI 模型配置实体
 */
@Data
@TableName(value = "ai_model_config", autoResultMap = true)
public class AiModelConfig {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String modelName;

    private String modelCode;

    private String provider;

    private String modelType;

    private String apiEndpoint;

    /**
     * API Key（AES-256-GCM 加密存储，读取自动解密；接口出口另行脱敏）
     */
    @TableField(typeHandler = EncryptTypeHandler.class)
    private String apiKey;

    private Integer maxTokens;

    private BigDecimal temperature;

    /**
     * 禁用思考模式(0:默认 1:请求注入 thinking.type=disabled，适用于 GLM-4.x 等思考类模型)
     */
    private Integer thinkingDisabled;

    /** 当前调用覆盖的推理档位。空值沿用模型默认，运行时副本之外不保存或接收此值。 */
    @JsonIgnore
    @TableField(exist = false)
    private String reasoningEffort;

    private Integer contextWindow;

    /** 人民币元每千输入 token，0 为尚未定价。 */
    private BigDecimal inputPrice;

    /** 人民币元每千输出 token，0 为尚未定价。 */
    private BigDecimal outputPrice;

    /** 仅价格变化时更新，健康探测和启停不产生新计价版本。 */
    @JsonIgnore
    private LocalDateTime priceTime;

    private Integer isDefault;

    /** 管理员启停状态。0 停用，1 启用。 */
    private Integer status;

    /** 最近健康探测结果。0 未探测，1 正常，2 异常。 */
    private Integer healthStatus;

    private String remark;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Integer deleted;
}
