package com.forge.modules.system.dto.user;

/** 诊断专用的角色菜单授权投影。保留停用菜单用于解释，不能直接作为授权集合。 */
public record PermissionSource(Long roleId, Long menuId, String menuName, String permission, Integer menuStatus) {}
