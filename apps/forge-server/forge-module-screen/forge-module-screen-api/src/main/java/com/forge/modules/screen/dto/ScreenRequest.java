package com.forge.modules.screen.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 大屏新增/修改请求
 *
 * @author standadmin
 */
@Data
@Schema(description = "大屏新增/修改请求")
public class ScreenRequest {

    @Schema(description = "ID（修改时必传）")
    private Long id;

    @NotBlank
    @Size(max = 64)
    @Schema(description = "路由编码")
    private String code;

    @NotBlank
    @Size(max = 128)
    @Schema(description = "显示名")
    private String name;

    @Size(max = 512)
    @Schema(description = "说明")
    private String description;

    @Schema(description = "主题")
    private String theme;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "草稿配置（JSON 字符串）")
    private String config;

    @Schema(description = "是否公开访问（0=否 1=是）")
    @Min(0)
    @Max(1)
    private Integer isPublic;

    @Schema(description = "访问授权类型（0=登录可访问 1=指定角色可访问）")
    @Min(0)
    @Max(1)
    private Integer accessType;

    @Schema(description = "已授权角色 ID 列表（accessType=1 时使用）")
    private List<Long> roleIds;
}
