package com.forge.modules.system.dto.user;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import lombok.Data;

import java.util.List;

/**
 * 用户请求
 *
 * @author standadmin
 */
@Schema(description = "用户信息请求")
@Data
public class UserRequest {

    @Schema(description = "用户ID（更新时必填）", example = "1")
    private Long id;

    @Schema(description = "用户名（登录账号）", example = "zhangsan", required = true)
    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 20, message = "用户名长度为3-20个字符")
    private String username;

    @Schema(description = "用户昵称", example = "张三", required = true)
    @NotBlank(message = "昵称不能为空")
    @Size(max = 30, message = "昵称长度不能超过30个字符")
    private String nickname;

    @Schema(description = "密码（新增时必填，需符合复杂度策略：8-32位、含大小写字母+数字+特殊字符）", example = "GoodPass#2026")
    private String password;

    @Schema(description = "手机号", example = "13800138000")
    private String phone;

    @Schema(description = "邮箱", example = "zhangsan@example.com")
    @Email(message = "邮箱格式不正确")
    @Size(max = 50, message = "邮箱长度不能超过50个字符")
    private String email;

    @Schema(description = "头像URL", example = "/uploads/avatar/default.png")
    private String avatar;

    @Schema(description = "所属部门ID", example = "100")
    private Long deptId;

    @Schema(description = "岗位ID列表", example = "[1, 2]")
    private List<Long> positionIds;

    /** 省略时新增为 0、更新保留原值。仅平台管理员可在 0 和 2 间变更。类型 1 仅在权限诊断中转换。 */
    @Schema(description = "账户类型（0 角色授权，1 历史管理员，2 平台超管）。历史管理员请通过权限诊断转换", example = "0")
    private Integer accountType;

    @Schema(description = "状态（0:禁用 1:启用）", example = "1")
    private Integer status;

    @Schema(description = "角色ID列表", example = "[1, 2]")
    private List<Long> roleIds;
}
