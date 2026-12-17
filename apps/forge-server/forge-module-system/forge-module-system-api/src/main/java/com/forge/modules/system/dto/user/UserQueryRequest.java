package com.forge.modules.system.dto.user;

import lombok.Data;

/**
 * 用户查询请求
 *
 * @author standadmin
 */
@Data
public class UserQueryRequest {

    private Long pageNum = 1L;
    private Long pageSize = 10L;
    private String username;
    private String nickname;
    private String phone;
    private String email;
    private Integer status;
    private Long deptId;

    /** 仅筛选存量类型 1 账号。列表和导出共用，空值与 false 不过滤。 */
    private Boolean legacyOnly;

    /** 数据权限SQL片段（由切面自动填充） */
    private String dataScope;
}
