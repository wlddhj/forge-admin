package com.forge.modules.system.service.dept;

import com.forge.modules.system.dto.dept.DeptImportResult;
import lombok.Getter;

/** 持有可报告的写入错误，抛出事务边界使此前的部门插入全部回滚。 */
@Getter
public class DeptImportWriteException extends RuntimeException {

    private final DeptImportResult result;

    /** @param result 批次的行错误和零新增结果 */
    public DeptImportWriteException(DeptImportResult result) {
        super("部门导入写入校验失败");
        this.result = result;
    }
}
