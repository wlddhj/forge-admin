package com.forge.modules.system.dto.dept;

import com.forge.modules.system.entity.SysUser;
import lombok.Data;
import org.dromara.core.trans.anno.Trans;
import org.dromara.core.trans.constant.TransType;
import org.dromara.core.trans.vo.TransPojo;

import java.time.LocalDateTime;

/** 部门列表及详情，包含当前负责人的账号信息。 */
@Data
public class DeptResponse implements TransPojo {
    private Long id;
    private String deptName;
    private Long parentId;
    private String ancestors;
    /** 历史负责人文本，供未绑定记录和旧客户端查看。 */
    private String leader;
    /** 当前负责人账号 ID，未关联用户时为 null。 */
    @Trans(type = TransType.SIMPLE, target = SysUser.class,
            fields = {"nickname", "username"}, refs = {"leaderName", "leaderUsername"})
    private Long leaderUserId;
    /** 负责人当前显示名称。 */
    private String leaderName;
    /** 负责人当前登录账号。 */
    private String leaderUsername;
    private String email;
    private String phone;
    private Integer status;
    private Integer sortOrder;
    private LocalDateTime createTime;
}
