package com.forge.modules.system.dto.dept;

/**
 * 部门负责人单选项。
 *
 * @param id 负责人用户 ID
 * @param username 登录账号，用于区分同名用户
 * @param nickname 用户显示名称
 */
public record DeptLeaderOption(Long id, String username, String nickname) {
}
