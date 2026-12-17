package com.forge.modules.system.dto.user;

/** 供业务选人批量查询的单项有效授权，包含成员编号和已按套餐、插件过滤的权限码。 */
public record MemberGrant(Long userId, String permission) {}
