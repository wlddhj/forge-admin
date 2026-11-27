package com.forge.modules.system.dto.position;

import com.forge.modules.system.entity.SysDept;
import lombok.Data;
import org.dromara.core.trans.anno.Trans;
import org.dromara.core.trans.constant.TransType;
import org.dromara.core.trans.vo.TransPojo;

import java.time.LocalDateTime;

/**
 * 岗位响应
 */
@Data
public class PositionResponse implements TransPojo {

    private Long id;
    private String positionName;
    private String positionCode;
    @Trans(type = TransType.SIMPLE, target = SysDept.class, fields = {"deptName"}, refs = {"deptName"})
    private Long deptId;
    private String deptName;
    private Integer sortOrder;
    private Integer status;
    private LocalDateTime createTime;
}
