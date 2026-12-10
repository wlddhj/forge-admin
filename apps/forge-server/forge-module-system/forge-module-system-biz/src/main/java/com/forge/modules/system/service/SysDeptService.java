package com.forge.modules.system.service;

import com.baomidou.mybatisplus.spring.service.IService;
import com.forge.modules.system.dto.dept.DeptImportResult;
import com.forge.modules.system.dto.dept.DeptLeaderOption;
import com.forge.modules.system.dto.dept.DeptRequest;
import com.forge.modules.system.dto.dept.DeptResponse;
import com.forge.modules.system.dto.dept.DeptTreeResponse;
import com.forge.modules.system.entity.SysDept;
import com.forge.modules.system.service.dept.DeptImportBatch;

import java.util.List;

/**
 * 部门服务接口
 *
 * @author standadmin
 */
public interface SysDeptService extends IService<SysDept> {

    /**
     * 查询部门列表
     */
    List<DeptResponse> listDepts(String deptName, Integer status);

    /**
     * 获取部门树
     */
    List<DeptTreeResponse> getDeptTree();

    /**
     * 获取部门详情
     */
    DeptResponse getDeptDetail(Long id);

    /** 查询当前操作租户可设为部门负责人的启用账号。 */
    List<DeptLeaderOption> listLeaderOptions();

    /**
     * 新增部门
     */
    void addDept(DeptRequest request);

    /**
     * 更新部门
     */
    void updateDept(DeptRequest request);

    /**
     * 删除部门
     */
    void deleteDept(Long id);

    /**
     * 检查导入所需的数据范围，并获取服务端解析的操作租户。
     *
     * @return 操作租户 ID，权限不足或无法识别租户时拒绝操作
     */
    Long requireDeptImportTenant();

    /**
     * 按操作租户的部门树校验导入批次，保留原 Excel 行号。
     *
     * @param batch 解析后的工作簿
     * @return 校验结果，新增数始终为 0
     */
    DeptImportResult validateDeptImport(DeptImportBatch batch);

    /**
     * 在租户写锁内重新验证并一次性新增部门。
     *
     * @param batch 解析后的工作簿
     * @param expectedTenantId 上传校验返回的租户，必须与当前操作租户相同
     * @return 批次结果，任一数据行有错时零新增
     */
    DeptImportResult importDepts(DeptImportBatch batch, Long expectedTenantId);

    /**
     * 获取指定部门的所有子部门（递归）
     */
    List<SysDept> getChildDepts(Long parentId);
}
