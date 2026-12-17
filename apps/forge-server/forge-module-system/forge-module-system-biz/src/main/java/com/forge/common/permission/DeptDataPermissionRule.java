package com.forge.common.permission;

import com.forge.common.enumeration.DataScope;
import com.forge.common.utils.DeptDataScopeUtils;
import com.forge.common.utils.UserContext;
import com.forge.framework.mybatis.permission.DataPermissionRule;
import com.forge.framework.mybatis.utils.MyBatisUtils;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/** 对启用 @DataPermission 的用户、岗位查询应用有效角色的数据范围。租户插件先限定业务租户。 */
@Component
@RequiredArgsConstructor
public class DeptDataPermissionRule implements DataPermissionRule {

    private final TenantProperties tenants;

    @Override
    public Set<String> getTableNames() {
        return Set.of("sys_user", "sys_position");
    }

    /** 缺少有效用户、业务租户或数据范围时返回恒假条件。只有 ALL 可省略本规则的过滤条件。 */
    @Override
    public Expression getExpression(String table, Alias alias) {
        var user = UserContext.get();
        if (user == null || user.getUserId() == null || user.getUserId() <= 0 || user.getMaxDataScope() == null) {
            return MyBatisUtils.buildNoPermissionExpression();
        }
        Long tenant = TenantContextHolder.getTenantId();
        if (Boolean.TRUE.equals(tenants.getEnable())) {
            if (tenant == null || tenant <= 0 || TenantContextHolder.isIgnore()
                    || (!user.isPlatformAdmin() && !tenant.equals(user.getTenantId()))) {
                return MyBatisUtils.buildNoPermissionExpression();
            }
        } else {
            tenant = 1L;
        }
        if (user.hasAllDataScope()) return null;
        if (user.getMaxDataScope() == DataScope.SELF) {
            return "sys_user".equals(table)
                    ? MyBatisUtils.buildEqualsExpression(table, alias, "id", user.getUserId())
                    : ownPositions(table, alias, user.getUserId(), tenant);
        }

        var departments = visibleDepartments(user);
        if (departments.isEmpty()) return MyBatisUtils.buildNoPermissionExpression();
        return MyBatisUtils.buildInExpression(table, alias, "dept_id", departments.toArray(Long[]::new));
    }

    /** SQL 规则和权限诊断复用同一部门展开逻辑。全部和本人范围不依赖部门列表。 */
    public static List<Long> visibleDepartments(UserContext user) {
        return switch (user.getMaxDataScope()) {
            case CUSTOM -> customDepartments(user);
            case DEPT -> user.getDeptId() == null ? List.of() : List.of(user.getDeptId());
            case DEPT_AND_CHILD -> DeptDataScopeUtils.getChildDeptIds(user.getDeptId());
            default -> List.of();
        };
    }

    /** 多个启用的自定义角色合并所选部门。空配置不能回退为本部门或全部。 */
    private static List<Long> customDepartments(UserContext user) {
        if (user.getRoles() == null) return List.of();
        return user.getRoles().stream()
                .filter(role -> role != null && role.getDataScope() == DataScope.CUSTOM && role.getDeptIds() != null)
                .flatMap(role -> role.getDeptIds().stream())
                .filter(id -> id != null && id > 0).distinct().toList();
    }

    /** 岗位 ID 与用户 ID 分属不同序列。子查询在租户插件之后构建，须显式限定关系表的租户。 */
    private Expression ownPositions(String table, Alias alias, long userId, long tenantId) {
        var positions = new PlainSelect().addSelectItems(new Column("position_id"))
                .withFromItem(new Table("sys_user_position"))
                .withWhere(MyBatisUtils.buildAndExpression(
                        MyBatisUtils.buildEqualsExpression(null, (String) null, "user_id", userId),
                        MyBatisUtils.buildEqualsExpression(null, (String) null, "tenant_id", tenantId)));
        var id = MyBatisUtils.buildColumn(table, alias == null ? null : alias.getName(), "id");
        return new InExpression(id, new ParenthesedSelect().withSelect(positions));
    }
}
