package com.forge.modules.system.dto.menu;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 新增或编辑菜单。外链由服务端依据路由路径判定。 */
@Data
public class MenuRequest {
    private Long id;
    @NotBlank(message = "菜单名称不能为空")
    private String menuName;
    private Long parentId;
    private String routePath;
    private String componentPath;
    private String redirectPath;
    private String icon;
    private Integer sortOrder;
    private Integer menuType;
    private String permission;
    private Integer status;
    private Integer visible;
    private Integer isExternal;
    /** 仅站内菜单生效，0 为当前窗口，1 为新窗口。省略时新增默认 0，编辑保留原值。 */
    @Min(value = 0, message = "新窗口打开标识只能为 0 或 1")
    @Max(value = 1, message = "新窗口打开标识只能为 0 或 1")
    private Integer isNewWindow;
    private Integer isCached;

    /**
     * 归属插件编码（null=底座菜单；标记后该菜单受插件启停过滤并可能被插件注册同步接管）
     */
    private String pluginCode;

    /**
     * 插件菜单节点键（同一插件内唯一，插件菜单 diff 的幂等键）
     */
    private String pluginMenuKey;
}
