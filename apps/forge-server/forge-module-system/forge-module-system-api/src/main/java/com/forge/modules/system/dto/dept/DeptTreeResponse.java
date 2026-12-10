package com.forge.modules.system.dto.dept;

import lombok.Data;
import java.util.List;

/** 部门树节点。 */
@Data
public class DeptTreeResponse {
    private Long id;
    private String deptName;
    private Long parentId;
    /** 历史负责人文本，供旧客户端查看。 */
    private String leader;
    /** 当前负责人账号 ID，未关联用户时为 null。 */
    private Long leaderUserId;
    private String email;
    private String phone;
    private Integer status;
    private Integer sortOrder;
    private List<DeptTreeResponse> children;
}
