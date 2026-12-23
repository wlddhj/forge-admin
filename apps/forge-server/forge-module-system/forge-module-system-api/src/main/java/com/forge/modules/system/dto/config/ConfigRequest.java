package com.forge.modules.system.dto.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 系统配置新增、编辑请求。 */
@Data
public class ConfigRequest {
    private Long id;

    @NotBlank(message = "配置名称不能为空")
    private String configName;

    @NotBlank(message = "配置键不能为空")
    private String configKey;

    /** 统一以字符串传输，boolean 类型仅允许小写 true 或 false。 */
    private String configValue;
    private String configType = "text";
    private String configGroup = "system";
    private String remark;
}
