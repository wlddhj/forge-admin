package com.forge.modules.system.dto.dept;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 新增或编辑部门的数据。 */
@Data
public class DeptRequest {
    private Long id;
    @NotBlank(message = "部门名称不能为空")
    private String deptName;
    private Long parentId;
    /** 旧客户端的负责人登录账号。提供 leaderUserId 时以 ID 为准。 */
    private String leader;
    /** 当前租户的负责人用户 ID。显式 null 清空，编辑时省略则保留。 */
    private Long leaderUserId;
    @JsonIgnore
    private boolean leaderUserIdPresent;
    private String email;
    private String phone;
    private Integer status;
    private Integer sortOrder;

    /** 区分显式清空与旧客户端省略字段。 */
    @JsonSetter("leaderUserId")
    public void setLeaderUserId(Long leaderUserId) {
        this.leaderUserId = leaderUserId;
        this.leaderUserIdPresent = true;
    }
}
