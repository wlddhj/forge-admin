package com.forge.modules.contract.framework.ai;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.contract.entity.CtContract;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.SysUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** 草稿标题建议。模型只接收原始标题，合同创建人确认后才可更改同一份草稿。 */
@Component
@RequiredArgsConstructor
public class ContractTitleAgent implements ApprovedAgent<ContractTitleAgent.Draft, ContractTitleAgent.Title, ContractTitleAgent.Rename> {
    private static final Spec SPEC = new Spec("contract-draft-title", "合同草稿标题建议", "contract.draft.title",
            "contract", "润色用户提供的合同标题，保留原意，不补充主体或金额。最终答案仅输出 JSON 对象，字段 title 为新标题。",
            List.of(), 1, 1, 30);
    private static final String EDIT = "contract:contract:update";
    private final CtContractMapper contracts;
    private final SysUserService users;
    private static final JsonMapper SNAPSHOTS = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    /** 服务端读取的输入快照，版本摘要只在本地使用。 */
    public record Draft(long id, String title, long owner, String revision) {}
    /** 模型唯一可提议的字段。 */
    public record Title(String title) {
        public Title {
            if (title == null || title.isBlank() || title.length() > 200 || title.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("建议标题必须为 1 至 200 字的单行文本");
            }
            title = title.strip();
        }
    }
    /** 冻结的写入参数。目标合同来自服务端 scope。 */
    public record Rename(String previous, String title, String revision, long owner) {}

    @Override public Spec spec() { return SPEC; }
    @Override public Class<Title> resultType() { return Title.class; }
    /** 单行标题润色可直接生成，节省交互请求的模型等待时间。 */
    @Override public boolean preferFastResponse() { return true; }
    @Override public Class<Rename> commandType() { return Rename.class; }
    @Override public int commandVersion() { return 1; }

    /** 只允许对当前租户中可编辑且有创建人的草稿发起提议。 */
    public Draft load(long id) {
        return snapshot(contracts.selectById(id));
    }

    @Override
    public Input prepare(Draft input, ToolExecutionContext scope) {
        if (!Long.toString(input.id()).equals(scope.resourceId())) {
            throw new BusinessException(403, "合同与授权资源不符");
        }
        return new Input(input.title(), List.of());
    }

    @Override
    public Optional<Proposal<Rename>> propose(Draft input, Title result, ToolExecutionContext scope) {
        if (!load(input.id()).equals(input)) {
            throw new BusinessException(409, "合同草稿已变化，请重新生成建议");
        }
        // 建议标题已在构造时去除首尾空白，按相同规则比较原标题。
        if (input.title().strip().equals(result.title())) {
            return Optional.empty();
        }
        return Optional.of(new Proposal<>(new Rename(input.title(), result.title(), input.revision(), input.owner()),
                Set.of(input.owner()), "合同 #" + input.id() + "\n原标题：" + input.title() + "\n建议标题：" + result.title()));
    }

    @Override
    public String execute(long operationId, Rename command, ToolExecutionContext scope, long approverId) {
        long id = Long.parseLong(scope.resourceId());
        // 命令行锁由底座持有；合同锁保证版本比较和修改之间不能插入另一次编辑或提交流程。
        var current = snapshot(contracts.selectOne(new LambdaQueryWrapper<CtContract>()
                .eq(CtContract::getId, id).last("FOR UPDATE")));
        if (current.owner() != approverId || current.owner() != command.owner()
                || !current.revision().equals(command.revision()) || !current.title().equals(command.previous())) {
            throw new BusinessException(409, "合同或审批人已变化，请重新生成建议");
        }
        var requester = users.getById(scope.userId());
        var owner = users.getById(approverId);
        if (!active(owner, scope.tenantId()) || !active(requester, scope.tenantId())
                || !users.getUserPermissionCodes(requester).contains(EDIT)) {
            throw new BusinessException(403, "发起人编辑权限或创建人资格已失效");
        }
        if (!current.title().equals(command.title())) {
            int updated = contracts.update(null, new LambdaUpdateWrapper<CtContract>()
                    .eq(CtContract::getId, id).eq(CtContract::getStatus, CtContract.STATUS_DRAFT)
                    .set(CtContract::getTitle, command.title()).set(CtContract::getUpdateBy, approverId));
            if (updated != 1) { throw new BusinessException(409, "合同草稿更新冲突"); }
        }
        // 在业务写入和运行终态共用的事务内回读，核验失败会回滚本次修改。
        var saved = contracts.selectById(id);
        if (saved == null || !Integer.valueOf(CtContract.STATUS_DRAFT).equals(saved.getStatus())
                || !command.title().equals(saved.getTitle())) {
            throw new BusinessException(409, "合同草稿标题写入核验失败");
        }
        return "合同草稿标题已更新并核验";
    }

    private boolean active(SysUser user, Long tenantId) {
        return user != null && Objects.equals(user.getTenantId(), tenantId) && Integer.valueOf(1).equals(user.getStatus())
                && (user.getLockTime() == null || !user.getLockTime().isAfter(LocalDateTime.now()));
    }

    private Draft snapshot(CtContract contract) {
        if (contract == null || !Integer.valueOf(CtContract.STATUS_DRAFT).equals(contract.getStatus())
                || contract.getCreateBy() == null) {
            throw new BusinessException(409, "需要有创建人的有效合同草稿");
        }
        // 覆盖同一秒内的合同内容编辑，避免仅靠 DATETIME 秒级精度判断版本。
        String revision = DigestUtil.sha256Hex(SNAPSHOTS.writeValueAsBytes(contract));
        return new Draft(contract.getId(), contract.getTitle(), contract.getCreateBy(), revision);
    }
}
