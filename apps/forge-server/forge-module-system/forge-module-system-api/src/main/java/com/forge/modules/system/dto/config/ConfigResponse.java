package com.forge.modules.system.dto.config;

import lombok.Data;
import java.time.LocalDateTime;

/** 系统配置列表和编辑详情的响应。 */
@Data
public class ConfigResponse {
    private Long id;
    private String configName;
    private String configKey;
    /** 业务 AI 入口在列表中仅返回手动值 true 或 false，参数异常及编辑详情中为 null。 */
    private String configValue;
    private String configType;
    private String configGroup;
    private Integer isSystem;
    private String remark;
    private LocalDateTime createTime;
}
