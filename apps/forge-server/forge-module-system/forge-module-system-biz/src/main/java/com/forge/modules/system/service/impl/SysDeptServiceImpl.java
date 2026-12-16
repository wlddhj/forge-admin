package com.forge.modules.system.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.ResultCode;
import com.forge.common.utils.DeptDataScopeUtils;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.dto.dept.DeptImportResult;
import com.forge.modules.system.dto.dept.DeptLeaderOption;
import com.forge.modules.system.dto.dept.DeptRequest;
import com.forge.modules.system.dto.dept.DeptResponse;
import com.forge.modules.system.dto.dept.DeptTreeResponse;
import com.forge.modules.system.entity.SysDept;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.mapper.SysDeptMapper;
import com.forge.modules.system.mapper.SysTenantMapper;
import com.forge.modules.system.mapper.SysUserMapper;
import com.forge.modules.system.service.SysDeptService;
import com.forge.modules.system.service.dept.DeptImportBatch;
import com.forge.modules.system.service.dept.DeptImportPlan;
import com.forge.modules.system.service.dept.DeptImportPlan.ResolvedRow;
import com.forge.modules.system.service.dept.DeptImportWriteException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 部门服务实现
 *
 * @author standadmin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysDeptServiceImpl extends ServiceImpl<SysDeptMapper, SysDept> implements SysDeptService {

    private static final Long DEFAULT_TENANT_ID = 1L;
    private final SysDeptMapper sysDeptMapper;
    private final SysTenantMapper sysTenantMapper;
    private final SysUserMapper sysUserMapper;
    private final TenantProperties tenantProperties;

    @Override
    public List<DeptResponse> listDepts(String deptName, Integer status) {
        LambdaQueryWrapper<SysDept> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StrUtil.isNotBlank(deptName), SysDept::getDeptName, deptName)
                .eq(status != null, SysDept::getStatus, status)
                .orderByAsc(SysDept::getSortOrder);

        List<SysDept> depts = list(wrapper);
        return depts.stream().map(this::convertToResponse).collect(Collectors.toList());
    }

    @Override
    // 不缓存:平台超管切换租户场景下,所有租户共享 key="'tree'" 会导致数据串台
    // 每次按当前 TenantContextHolder.tenantId 查(MP 自动注入)
    public List<DeptTreeResponse> getDeptTree() {
        List<SysDept> depts = lambdaQuery()
                .eq(SysDept::getStatus, 1)
                .orderByAsc(SysDept::getSortOrder)
                .list();
        return buildDeptTree(depts, 0L);
    }

    @Override
    public DeptResponse getDeptDetail(Long id) {
        SysDept dept = getById(id);
        if (dept == null) {
            throw new BusinessException("部门不存在");
        }
        return convertToResponse(dept);
    }

    @Override
    public List<DeptLeaderOption> listLeaderOptions() {
        return sysUserMapper.selectList(eligibleLeaders(getWriteTenant()).orderByAsc(SysUser::getUsername))
                .stream().map(user -> new DeptLeaderOption(user.getId(), user.getUsername(), user.getNickname())).toList();
    }

    @Override
    @CacheEvict(value = "dept", allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void addDept(DeptRequest request) {
        Long tenantId = getWriteTenant();
        lockDepartmentWrite(tenantId);
        SysDept parent = null;
        if (request.getParentId() != null && request.getParentId() > 0) {
            parent = getById(request.getParentId());
            if (parent == null || !tenantId.equals(parent.getTenantId())) {
                throw new BusinessException("父部门不存在或不属于当前租户");
            }
        }
        SysDept dept = buildDept(request, tenantId, parent);
        assignLeader(dept, resolveRequestedLeader(tenantId, request));
        save(dept);
        refreshDeptTreeAfterCommit();
    }

    @Override
    @CacheEvict(value = "dept", allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void updateDept(DeptRequest request) {
        Long tenantId = getWriteTenant();
        lockDepartmentWrite(tenantId);
        SysDept dept = getById(request.getId());
        if (dept == null || !tenantId.equals(dept.getTenantId())) {
            throw new BusinessException("部门不存在");
        }
        // 跨租户防护：普通用户只能改本租户部门；平台超管（accountType==2）可改任意租户
        Long currentTenantId = UserContext.get().getTenantId();
        UserContext currentUser = UserContext.get();
        boolean isPlatformAdmin = currentUser != null && currentUser.isPlatformAdmin();
        if (!isPlatformAdmin && currentTenantId != null
                && !currentTenantId.equals(dept.getTenantId())) {
            throw new BusinessException("无权修改其他租户的部门");
        }
        BeanUtil.copyProperties(request, dept, "leader", "leaderUserId");
        if (shouldUpdateLeader(request, dept)) {
            assignLeader(dept, resolveRequestedLeader(tenantId, request));
        }
        // tenantId 不允许通过 updateDept 变更（防止跨租户迁移），由 TenantLineInnerInterceptor 自动保持
        updateById(dept);
        refreshDeptTreeAfterCommit();
    }

    @Override
    @CacheEvict(value = "dept", allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void deleteDept(Long id) {
        lockDepartmentWrite(getWriteTenant());
        // 检查是否存在子部门
        if (sysDeptMapper.hasChildren(id) > 0) {
            throw new BusinessException(ResultCode.DEPT_HAS_CHILDREN);
        }
        // 检查部门下是否存在用户
        if (sysDeptMapper.hasUsers(id) > 0) {
            throw new BusinessException(ResultCode.DEPT_HAS_USERS);
        }
        // 检查部门下是否存在岗位
        if (sysDeptMapper.hasPositions(id) > 0) {
            throw new BusinessException(ResultCode.DEPT_HAS_POSITIONS);
        }
        removeById(id);
        refreshDeptTreeAfterCommit();
    }

    @Override
    public Long requireDeptImportTenant() {
        UserContext user = UserContext.get();
        // 平台部门导入是显式的业务授权，不能据此推导通用查询拥有全部数据范围。
        if (user == null || !(user.isPlatformAdmin() || user.hasAllDataScope())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "部门导入需要当前租户的全部数据权限");
        }
        Long tenantId = getWriteTenant();
        if (Boolean.TRUE.equals(tenantProperties.getEnable()) && !user.isPlatformAdmin()
                && !tenantId.equals(user.getTenantId())) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        return tenantId;
    }

    @Override
    public DeptImportResult validateDeptImport(DeptImportBatch batch) {
        Long tenantId = requireDeptImportTenant();
        return resolveDeptImport(batch, tenantId).result(tenantId, 0);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DeptImportResult importDepts(DeptImportBatch batch, Long expectedTenantId) {
        Long tenantId = requireDeptImportTenant();
        if (!tenantId.equals(expectedTenantId)) {
            throw new BusinessException("当前租户已切换，请重新校验文件");
        }
        // 获锁后才读部门树，保证复核和落库之间没有同租户的其他部门写入。
        lockDepartmentWrite(tenantId);
        DeptImportPlan plan = resolveDeptImport(batch, tenantId);
        if (!plan.isValid()) {
            return plan.result(tenantId, 0);
        }
        Map<Integer, SysDept> created = new HashMap<>();
        for (ResolvedRow item : plan.orderedRows()) {
            SysDept parent = item.importedParent() == null ? item.existingParent()
                    : created.get(item.importedParent().row().rowNumber());
            SysDept dept = buildDept(item.row().request(), tenantId, parent);
            assignLeader(dept, item.leader());
            if (dept.getAncestors().length() > DeptImportPlan.MAX_ANCESTORS_LENGTH) {
                throw new DeptImportWriteException(plan.ancestorLimitResult(tenantId, item.row()));
            }
            if (!save(dept) || dept.getId() == null) {
                throw new BusinessException("部门新增失败，整批未写入，请重试");
            }
            created.put(item.row().rowNumber(), dept);
        }
        refreshDeptTreeAfterCommit();
        return plan.result(tenantId, created.size());
    }

    private DeptImportPlan resolveDeptImport(DeptImportBatch batch, Long tenantId) {
        // 显式限制租户，关闭多租户拦截器的单租部署也只解析默认租户的数据。
        List<SysDept> departments = lambdaQuery().eq(SysDept::getTenantId, tenantId).list();
        List<String> usernames = batch.rows().stream().map(row -> row.request().getLeader())
                .filter(Objects::nonNull).distinct().toList();
        Map<String, SysUser> leaders = usernames.isEmpty() ? Map.of() : sysUserMapper.selectList(
                        eligibleLeaders(tenantId).in(SysUser::getUsername, usernames)).stream()
                .collect(Collectors.toMap(SysUser::getUsername, user -> user));
        return DeptImportPlan.resolve(batch, departments, leaders);
    }

    private LambdaQueryWrapper<SysUser> eligibleLeaders(Long tenantId) {
        return new LambdaQueryWrapper<SysUser>().select(SysUser::getId, SysUser::getUsername, SysUser::getNickname)
                .eq(SysUser::getTenantId, tenantId).eq(SysUser::getStatus, 1);
    }

    private SysUser resolveRequestedLeader(Long tenantId, DeptRequest request) {
        Long id = request.getLeaderUserId();
        String username = request.isLeaderUserIdPresent() ? null : StrUtil.trimToNull(request.getLeader());
        if (id == null && username == null) {
            return null;
        }
        SysUser leader = sysUserMapper.selectOne(eligibleLeaders(tenantId)
                .eq(id != null, SysUser::getId, id)
                .eq(username != null, SysUser::getUsername, username));
        if (leader == null) {
            throw new BusinessException("负责人必须是当前租户的启用账号");
        }
        return leader;
    }

    private boolean shouldUpdateLeader(DeptRequest request, SysDept dept) {
        if (request.isLeaderUserIdPresent()) {
            // 保存其他字段时可保留现有负责人，显式提交 null 则清除 ID 和历史文本。
            return request.getLeaderUserId() == null || !request.getLeaderUserId().equals(dept.getLeaderUserId());
        }
        return request.getLeader() != null && !request.getLeader().equals(dept.getLeader());
    }

    private void assignLeader(SysDept dept, SysUser leader) {
        dept.setLeaderUserId(leader == null ? null : leader.getId());
        dept.setLeader(leader == null ? null : leader.getUsername());
    }

    private Long getWriteTenant() {
        // 平台超管切换租户时，请求上下文是操作租户，JWT 的所属租户不随之变化。
        Long tenantId = Boolean.TRUE.equals(tenantProperties.getEnable()) ? TenantContextHolder.getTenantId() : DEFAULT_TENANT_ID;
        if (tenantId == null) {
            throw new BusinessException("无法识别当前租户，请检查请求头 X-Tenant-Id");
        }
        return tenantId;
    }

    private void lockDepartmentWrite(Long tenantId) {
        if (sysTenantMapper.lockForDepartmentWrite(tenantId) == null) {
            throw new BusinessException("当前租户不可用，请刷新后重试");
        }
    }

    /** 单条新增和 Excel 导入共用顶级部门及父链字段的构建方式。 */
    private SysDept buildDept(DeptRequest request, Long tenantId, SysDept parent) {
        SysDept dept = new SysDept();
        BeanUtil.copyProperties(request, dept, "leader", "leaderUserId");
        dept.setTenantId(tenantId);
        dept.setParentId(parent == null ? 0L : parent.getId());
        dept.setAncestors(parent == null ? "0" : parent.getAncestors() + "," + parent.getId());
        return dept;
    }

    private void refreshDeptTreeAfterCommit() {
        // 回滚的部门不能进入权限树。同一次导入只注册一次刷新。
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                refreshDeptTreeCache();
            }
        });
    }

    /**
     * 部门树缓存为跨租户全局快照（deptId 全局唯一保证子树查询正确），
     * 重建须全量查询：临时跳过租户过滤（ThreadLocal 当前线程直接生效，恢复语义同 TenantIgnoreAspect）
     */
    private synchronized void refreshDeptTreeCache() {
        Boolean previous = TenantContextHolder.isIgnore() ? Boolean.TRUE : null;
        TenantContextHolder.setIgnore(true);
        try {
            List<DeptDataScopeUtils.DeptInfo> deptInfos = list().stream()
                    .map(dept -> new DeptDataScopeUtils.DeptInfo(dept.getId(), dept.getParentId(), dept.getAncestors()))
                    .toList();
            DeptDataScopeUtils.buildDeptTreeCache(deptInfos);
        } catch (Exception e) {
            log.error("部门变更后重建部门树缓存失败", e);
        } finally {
            TenantContextHolder.setIgnore(previous);
        }
    }

    private List<DeptTreeResponse> buildDeptTree(List<SysDept> depts, Long parentId) {
        List<DeptTreeResponse> tree = new ArrayList<>();

        Map<Long, List<SysDept>> deptMap = depts.stream()
                .collect(Collectors.groupingBy(SysDept::getParentId));

        List<SysDept> parentDepts = deptMap.getOrDefault(parentId, new ArrayList<>());
        for (SysDept dept : parentDepts) {
            DeptTreeResponse node = convertToTreeResponse(dept);
            node.setChildren(buildDeptTree(depts, dept.getId()));
            tree.add(node);
        }

        return tree;
    }

    private DeptResponse convertToResponse(SysDept dept) {
        DeptResponse response = new DeptResponse();
        BeanUtil.copyProperties(dept, response);
        return response;
    }

    private DeptTreeResponse convertToTreeResponse(SysDept dept) {
        DeptTreeResponse response = new DeptTreeResponse();
        BeanUtil.copyProperties(dept, response);
        return response;
    }

    @Override
    public List<SysDept> getChildDepts(Long parentId) {
        List<SysDept> result = new ArrayList<>();
        // 获取所有部门
        List<SysDept> allDepts = lambdaQuery()
                .eq(SysDept::getStatus, 1)
                .list();

        // 递归获取子部门
        collectChildDepts(allDepts, parentId, result);
        return result;
    }

    /**
     * 递归收集子部门
     */
    private void collectChildDepts(List<SysDept> allDepts, Long parentId, List<SysDept> result) {
        for (SysDept dept : allDepts) {
            if (parentId.equals(dept.getParentId())) {
                result.add(dept);
                collectChildDepts(allDepts, dept.getId(), result);
            }
        }
    }
}
