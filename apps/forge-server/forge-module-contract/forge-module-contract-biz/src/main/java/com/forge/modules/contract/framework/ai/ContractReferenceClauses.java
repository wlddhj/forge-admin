package com.forge.modules.contract.framework.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.contract.entity.CtTemplate;
import com.forge.modules.contract.entity.CtTemplateVersion;
import com.forge.modules.contract.mapper.CtTemplateMapper;
import com.forge.modules.contract.mapper.CtTemplateVersionMapper;
import lombok.RequiredArgsConstructor;
import org.jsoup.Jsoup;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 按当前分类检索启用模板的条款摘要。模型只能检索本次授权并截短的参考文本。 */
@Component
@RequiredArgsConstructor
public class ContractReferenceClauses {
    private static final int MAX_TEMPLATES = 8;
    private static final int MAX_HTML_CHARS = 48_000;
    private static final int MAX_POOL = 8;
    private static final int MAX_MATCHES = 3;
    private static final Set<String> REQUIRED_PERMISSIONS = Set.of("contract:template:list", "contract:template:version");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    static final TypedReadTool<Search, Matches> TOOL = new TypedReadTool<>("contract_reference_clauses",
            "合同参考条款检索", "contract", "在当前合同分类内查找相关参考条款，返回来源模板及版本",
            Search.class, Matches.class);

    private final CtTemplateMapper templates;
    private final CtTemplateVersionMapper versions;
    private final TenantProperties tenants;

    /** 条款主题，最长 80 字符；分类和版本范围由服务端绑定。 */
    public record Search(String topic) {
        public Search {
            if (topic == null || topic.isBlank() || topic.length() > 80) throw new IllegalArgumentException("参考条款主题无效");
            topic = topic.strip();
        }
    }

    /** 可追溯的条款片段。ID 用字符串保存，避免前端或模型精度丢失。 */
    public record Clause(String templateId, String templateName, String versionId, Integer versionNo, String heading, String text) {}

    /** 工具返回的小批已授权参考条款。 */
    public record Matches(List<Clause> clauses) {}

    /** 查询同租户同分类的启用模板当前版本。缺少额外模板读取权限时仍可正常起草。 */
    public List<Clause> load(long categoryId, String requirements) {
        if (!canRead()) return List.of();
        var enabled = templates.selectList(enabledTemplates(categoryId)
                .select(CtTemplate::getId, CtTemplate::getName, CtTemplate::getCurrentVersionId)
                .isNotNull(CtTemplate::getCurrentVersionId)
                .orderByDesc(CtTemplate::getUpdateTime, CtTemplate::getId).last("LIMIT " + MAX_TEMPLATES));
        if (enabled.isEmpty()) return List.of();
        var selected = versions.selectList(new LambdaQueryWrapper<CtTemplateVersion>()
                .select(CtTemplateVersion::getId, CtTemplateVersion::getTemplateId, CtTemplateVersion::getVersionNo,
                        CtTemplateVersion::getContentHtml)
                .in(CtTemplateVersion::getId, enabled.stream().map(CtTemplate::getCurrentVersionId).toList()))
                .stream().collect(Collectors.toMap(CtTemplateVersion::getId, version -> version));
        var clauses = new ArrayList<Clause>();
        for (var template : enabled) {
            var version = selected.get(template.getCurrentVersionId());
            if (version != null && template.getId().equals(version.getTemplateId())) {
                clauses.addAll(extract(template, version));
            }
        }
        return rank(clauses, requirements, MAX_POOL, false);
    }

    /** 断点续跑保留原版本，复核源模板仍启用、同分类且旧版本仍存在。 */
    public List<Clause> restore(long categoryId, List<Clause> snapshot) {
        if (snapshot.isEmpty() || !canRead()) return List.of();
        var ids = snapshot.stream().map(clause -> Long.valueOf(clause.templateId())).distinct().toList();
        var enabled = templates.selectList(enabledTemplates(categoryId).select(CtTemplate::getId).in(CtTemplate::getId, ids))
                .stream().map(CtTemplate::getId).collect(Collectors.toSet());
        if (enabled.isEmpty()) return List.of();
        var versionIds = snapshot.stream().map(clause -> Long.valueOf(clause.versionId())).distinct().toList();
        var owners = versions.selectList(new LambdaQueryWrapper<CtTemplateVersion>()
                .select(CtTemplateVersion::getId, CtTemplateVersion::getTemplateId).in(CtTemplateVersion::getId, versionIds))
                .stream().collect(Collectors.toMap(CtTemplateVersion::getId, CtTemplateVersion::getTemplateId));
        return snapshot.stream().filter(clause -> {
            var templateId = Long.valueOf(clause.templateId());
            return enabled.contains(templateId) && templateId.equals(owners.get(Long.valueOf(clause.versionId())));
        }).toList();
    }

    /** 当前主题最多提供三条参考，运行历史记录来源版本而不记录条款正文。 */
    static TypedReadTool.Output<Matches> search(List<Clause> allowed, String topic) {
        var matches = new Matches(rank(allowed, topic, MAX_MATCHES, true));
        var sources = matches.clauses().stream().map(clause -> clause.templateId() + "/v" + clause.versionNo()).distinct().toList();
        return new TypedReadTool.Output<>(matches, matches,
                "匹配 " + matches.clauses().size() + " 条参考" + (sources.isEmpty() ? "。" : "，来源模板及版本 " + String.join("、", sources)));
    }

    /** 将本章主题对应的少量固定参考交给模型，跨章节无需重新执行检索工具。 */
    static String chapterContext(List<Clause> snapshot, String topic) {
        var relevant = rank(snapshot, topic, MAX_MATCHES, true);
        if (relevant.isEmpty()) return "";
        var context = new StringBuilder("\n同类模板参考资料（只供条款安排和术语参考）：\n");
        relevant.forEach(clause -> context.append("- ").append(clause.templateName())
                .append(" v").append(clause.versionNo()).append(" · ").append(clause.heading())
                .append("：").append(clause.text()).append('\n'));
        return context.toString();
    }

    private boolean canRead() {
        if (TenantContextHolder.isIgnore() || Boolean.TRUE.equals(tenants.getEnable()) && TenantContextHolder.getTenantId() == null) {
            return false;
        }
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated()
                && auth.getAuthorities().stream().map(granted -> granted.getAuthority()).collect(Collectors.toSet())
                .containsAll(REQUIRED_PERMISSIONS);
    }

    private static LambdaQueryWrapper<CtTemplate> enabledTemplates(long categoryId) {
        return new LambdaQueryWrapper<CtTemplate>().eq(CtTemplate::getCategoryId, categoryId)
                .eq(CtTemplate::getStatus, CtTemplate.STATUS_ENABLED);
    }

    /** 按模板小标题取纯文本段落，保留变量名，附件和富文本内容无需外发。 */
    private static List<Clause> extract(CtTemplate template, CtTemplateVersion version) {
        var document = Jsoup.parseBodyFragment(clip(Objects.toString(version.getContentHtml(), ""), MAX_HTML_CHARS));
        document.select("script,style,img").remove();
        var result = new ArrayList<Clause>();
        String heading = "正文";
        for (var block : document.select("h1,h2,h3,h4,h5,h6,p,li")) {
            String text = block.text();
            if (text.isBlank()) continue;
            if (block.normalName().startsWith("h")) {
                heading = clip(text, 60);
            } else {
                result.add(new Clause(template.getId().toString(), clip(template.getName(), 80), version.getId().toString(),
                        version.getVersionNo(), heading, clip(text, 260)));
            }
            if (result.size() >= 24) break;
        }
        return result;
    }

    private static List<Clause> rank(List<Clause> clauses, String topic, int limit, boolean requireMatch) {
        var terms = pairs(clip(topic, 700));
        return clauses.stream().map(clause -> new ScoredClause(clause, score(clause, terms)))
                .filter(item -> !requireMatch || item.score() > 0)
                .sorted(Comparator.comparingLong(ScoredClause::score).reversed()).limit(limit).map(ScoredClause::clause).toList();
    }

    private record ScoredClause(Clause clause, long score) {}

    private static long score(Clause clause, Set<String> terms) {
        return 3L * pairs(clause.heading()).stream().filter(terms::contains).count()
                + pairs(clause.text()).stream().filter(terms::contains).count();
    }

    /** 相邻字对可匹配中文条款主题，并兼容短英文关键词。 */
    private static Set<String> pairs(String text) {
        var terms = new HashSet<String>();
        for (String part : SEPARATORS.split(text.toLowerCase(Locale.ROOT))) {
            for (int i = 0; i + 1 < part.length(); i++) terms.add(part.substring(i, i + 2));
        }
        return terms;
    }

    private static String clip(String text, int length) {
        return text.substring(0, Math.min(text.length(), length));
    }
}
