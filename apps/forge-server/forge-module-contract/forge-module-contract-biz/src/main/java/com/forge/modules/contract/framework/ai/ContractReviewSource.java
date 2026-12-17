package com.forge.modules.contract.framework.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.contract.dto.FieldDef;
import com.forge.modules.contract.entity.CtContract;
import com.forge.modules.contract.framework.html.ContractHtmlProcessor;
import com.forge.modules.contract.mapper.CtCategoryMapper;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.contract.mapper.CtTemplateMapper;
import com.forge.modules.contract.service.ContractTemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 从当前租户的合同绑定版本读取与预览同口径的已填充正文。 */
@Component
@RequiredArgsConstructor
public class ContractReviewSource {
    private final CtContractMapper contracts;
    private final CtTemplateMapper templates;
    private final ContractTemplateService versions;
    private final CtCategoryMapper categories;
    private final TenantProperties tenants;

    private void requireTenant() {
        if (TenantContextHolder.isIgnore()
                || Boolean.TRUE.equals(tenants.getEnable()) && TenantContextHolder.getTenantId() == null) {
            throw new BusinessException(403, "请在有效租户内查看合同评审");
        }
    }

    /** 与单份评审报告读取使用同一租户、数据权限及逻辑删除条件，只读取合同编号。 */
    List<Long> visibleIds(List<Long> ids) {
        requireTenant();
        return contracts.selectList(new LambdaQueryWrapper<CtContract>().select(CtContract::getId)
                .in(CtContract::getId, ids)).stream().map(CtContract::getId).toList();
    }

    /** 调用方先校验合同列表和评审权限，资源读取仍须有有效租户。 */
    CtContract requireVisible(Long id) {
        requireTenant();
        var contract = contracts.selectById(id);
        if (contract == null) throw new BusinessException(404, "合同不存在");
        return contract;
    }

    /** 发起和执行限定合同草稿，读取本人历史报告时允许查看已提交合同。 */
    Content load(Long id, boolean requireDraft) {
        var contract = requireVisible(id);
        if (requireDraft && !Integer.valueOf(CtContract.STATUS_DRAFT).equals(contract.getStatus())) {
            throw new BusinessException(409, "仅支持已保存的合同草稿");
        }
        var template = templates.selectById(contract.getTemplateId());
        var category = template == null ? null : categories.selectById(template.getCategoryId());
        var policy = ContractReviewPolicy.fromCategory(category == null ? null : category.getCategoryCode());
        String categoryName = category == null ? "通用" : Objects.toString(category.getCategoryName(), "通用");
        var version = versions.getVersion(contract.getTemplateVersionId());
        if (!Objects.equals(version.getTemplateId(), contract.getTemplateId())) {
            throw new BusinessException(404, "合同绑定的模板版本不存在");
        }
        String html = ContractHtmlProcessor.fillChips(version.getContentHtml(), contract.getFieldValues());
        List<FieldDef> fields = Objects.requireNonNullElse(version.getFieldDefs(), List.of());
        var missing = fields.stream()
                .filter(field -> Boolean.TRUE.equals(field.getRequired()))
                .filter(field -> isUnfilled(contract.getFieldValues(), field.getKey()))
                .map(field -> Objects.toString(field.getLabel(), field.getKey())).distinct().toList();
        // 管理备注不影响正文。未填字段另参与指纹，避免变量值恰好等于模板标签时复用旧结论。
        String revision = fingerprint(contract.getTemplateVersionId() + "\n" + contract.getTitle() + "\n"
                + Objects.toString(contract.getContractNo(), "") + "\n" + policy.name() + "\n" + categoryName + "\n"
                + html + "\n" + missing);
        return new Content(revision, version.getVersionNo(), html, missing, categoryName, policy);
    }

    private static boolean isUnfilled(Map<String, Object> values, String key) {
        Object value = values == null ? null : values.get(key);
        return value == null || String.valueOf(value).isBlank();
    }

    private static String fingerprint(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 不可用", impossible);
        }
    }

    /** 正文只在获授权的本次执行中读取，任务输入保存版本指纹。 */
    record Content(String revision, Integer versionNo, String html, List<String> missing, String categoryName,
                   ContractReviewPolicy policy) {}
}
