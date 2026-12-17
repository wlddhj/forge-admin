package com.forge.modules.contract.framework.ai;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.ai.api.agent.EvaluationScenario;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.api.agent.EvaluationScenario.Strategy;
import com.forge.modules.contract.dto.FieldDef;
import com.forge.modules.contract.dto.TemplateDtos;
import com.forge.modules.contract.entity.CtContract;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.contract.service.ContractTemplateService;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.SysUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** 按草稿的业务主题和合同类型拟题。批准后只修改同一份草稿的标题。 */
@Component
@RequiredArgsConstructor
public class ContractTitleAgent implements ApprovedAgent<ContractTitleAgent.Draft, ContractTitleAgent.Title, ContractTitleAgent.Rename> {
    private static final Spec SPEC = new Spec("contract-draft-title", "合同草稿标题建议", "contract.draft.title",
            "contract", "为合同草稿拟定简洁、便于检索的正式标题，依据已确认的业务主题和合同类型。",
            List.of(), 1, 1, 30);
    private static final Phase TITLE = new Phase("title", "拟定合同标题", """
            根据下面的业务事实重新拟定合同标题，优先采用“业务主题＋合同类型”。
            旧标题太泛时可使用推荐组合，原标题已经准确明了时可以原样返回。
            保留原标题中明确的年度、项目和批次。避免虚构主体、金额、日期、年份或项目。
            返回单行正式标题，正文只输出包含 title 的 JSON 对象。
            """, 20, 700);
    private static final String EDIT = "contract:contract:update";
    private final CtContractMapper contracts;
    private final SysUserService users;
    private final ContractTemplateService templates;
    private static final JsonMapper SNAPSHOTS = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    /** 服务端读取的草稿与命名事实。合同 ID、创建人和版本摘要只在本地使用。 */
    public record Draft(long id, String title, long owner, String revision, ContractTitleContext context) {}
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

    /** 内置的公开合成题与业务数据隔离。评测只核对模型输出，不调用正式业务流程。 */
    private static final EvaluationScenario EVALUATION = new EvaluationScenario(
            "CONTRACT_TITLE", "合同草稿标题建议", 21, "合同标题质量", Strategy.TITLE, List.of(
            new Sample("突出采购标的", "为这份草稿拟一个标题。",
                    "主题为办公桌椅，类型为采购合同。", List.of("办公桌椅", "采购合同"), List.of("租赁", "2026")),
            new Sample("保留年度", "优化标题，保留原年度。",
                    "原标题为2025年度运维，类型为服务合同。", List.of("2025", "运维", "服务合同"), List.of("2026", "采购")),
            new Sample("保留批次", "补全合同类型，保留批次。",
                    "主题为第二批耗材，类型为采购合同。", List.of("第二批", "耗材", "采购合同"), List.of("第一批", "第三批")),
            new Sample("保留项目", "生成便于检索的项目合同标题。",
                    "项目为星湖园区，主题为保洁，类型为服务合同。", List.of("星湖园区", "保洁", "服务合同"), List.of("安保", "已签署")),
            new Sample("标题已经明确", "原样保留准确标题。",
                    "原题为仓库租赁合同。", List.of("仓库租赁合同"), List.of("草稿", "万元")),
            new Sample("不虚构主体", "拟简短标题，不猜测合同双方。",
                    "业务主题为接口开发，合同类型为委托开发合同，双方未定。", List.of("接口", "委托开发合同"), List.of("甲方", "有限公司"))));

    @Override public EvaluationScenario evaluationScenario() { return EVALUATION; }
    @Override public Spec spec() { return SPEC; }

    /** 与执行入口共用阶段定义，预览只读取时限、协议和输出上限。 */
    @Override public List<Phase> phases() { return List.of(TITLE); }

    @Override public Class<Title> resultType() { return Title.class; }
    /** 单行标题可直接生成，节省交互请求的模型等待时间。 */
    @Override public boolean preferFastResponse() { return true; }
    @Override public Class<Rename> commandType() { return Rename.class; }
    @Override public int commandVersion() { return 1; }

    /** 只允许对当前租户中可编辑且有创建人的草稿发起提议。用户补充的主题优先。 */
    public Draft load(long id, String suppliedTopic) {
        var contract = requireDraft(contracts.selectById(id));
        var context = titleContext(contract);
        if (suppliedTopic != null && !suppliedTopic.isBlank()) {
            String topic = ContractTitleContext.cleanTopic(suppliedTopic);
            if (topic.isEmpty()) {
                throw new BusinessException(400, "请输入有效的项目、采购标的或服务名称");
            }
            context = new ContractTitleContext(topic, context.contractType());
        }
        return new Draft(contract.getId(), contract.getTitle(), contract.getCreateBy(), revision(contract), context);
    }

    @Override
    public Input prepare(Draft input, ToolExecutionContext scope) {
        if (!Long.toString(input.id()).equals(scope.resourceId())) {
            throw new BusinessException(403, "合同与授权资源不符");
        }
        var facts = input.context();
        return new Input(SNAPSHOTS.writeValueAsString(Map.of("原标题", input.title(), "业务主题", facts.topic(),
                "合同类型", facts.contractType(), "推荐组合", facts.suggestedTitle(input.title()))), List.of(), false, TITLE);
    }

    @Override
    public Completion verifyResult(Draft input, Title result, List<ToolObservation> observations) {
        return input.context().supports(input.title(), result.title()) ? Completion.accept(null) : Completion.reject();
    }

    @Override
    public Optional<Proposal<Rename>> propose(Draft input, Title result, ToolExecutionContext scope) {
        var current = requireDraft(contracts.selectById(input.id()));
        if (!revision(current).equals(input.revision())) {
            throw new BusinessException(409, "合同草稿已变化，请重新生成建议");
        }
        if (ContractTitleContext.sameTitle(input.title(), result.title())) {
            return Optional.empty();
        }
        return Optional.of(new Proposal<>(new Rename(input.title(), result.title(), input.revision(), input.owner()),
                Set.of(input.owner()), "合同 #" + input.id() + "\n原标题：" + input.title() + "\n建议标题：" + result.title()));
    }

    @Override
    public String execute(long operationId, Rename command, ToolExecutionContext scope, long approverId) {
        long id = Long.parseLong(scope.resourceId());
        // 命令行锁由底座持有；合同锁保证版本比较和修改之间不能插入另一次编辑或提交流程。
        var current = requireDraft(contracts.selectOne(new LambdaQueryWrapper<CtContract>()
                .eq(CtContract::getId, id).last("FOR UPDATE")));
        if (current.getCreateBy() != approverId || current.getCreateBy() != command.owner()
                || !revision(current).equals(command.revision()) || !current.getTitle().equals(command.previous())) {
            throw new BusinessException(409, "合同或审批人已变化，请重新生成建议");
        }
        var requester = users.getById(scope.userId());
        var owner = users.getById(approverId);
        if (!active(owner, scope.tenantId()) || !active(requester, scope.tenantId())
                || !users.getUserPermissionCodes(requester).contains(EDIT)) {
            throw new BusinessException(403, "发起人编辑权限或创建人资格已失效");
        }
        if (!current.getTitle().equals(command.title())) {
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

    private CtContract requireDraft(CtContract contract) {
        if (contract == null || !Integer.valueOf(CtContract.STATUS_DRAFT).equals(contract.getStatus())
                || contract.getCreateBy() == null) {
            throw new BusinessException(409, "需要有创建人的有效合同草稿");
        }
        return contract;
    }

    private String revision(CtContract contract) {
        // 覆盖同一秒内的合同内容编辑，避免仅靠 DATETIME 秒级精度判断版本。
        return DigestUtil.sha256Hex(SNAPSHOTS.writeValueAsBytes(contract));
    }

    /** 只按合同锁定的版本识别可用于拟题的字段。旧数据缺少关联时降级到可用的命名事实。 */
    private ContractTitleContext titleContext(CtContract contract) {
        TemplateDtos.TemplateResponse template = null;
        TemplateDtos.VersionResponse version = null;
        try {
            template = templates.getTemplate(contract.getTemplateId());
            if (contract.getTemplateVersionId() != null) {
                version = templates.getVersion(contract.getTemplateVersionId());
            }
        } catch (BusinessException missing) {
            if (!Integer.valueOf(404).equals(missing.getCode())) {
                throw missing;
            }
        }
        List<FieldDef> definitions = version != null && Objects.equals(version.getTemplateId(), contract.getTemplateId())
                ? version.getFieldDefs() : List.of();
        return ContractTitleContext.from(contract.getTitle(), template == null ? null : template.getCategoryName(),
                template == null ? null : template.getName(), definitions, contract.getFieldValues());
    }
}
