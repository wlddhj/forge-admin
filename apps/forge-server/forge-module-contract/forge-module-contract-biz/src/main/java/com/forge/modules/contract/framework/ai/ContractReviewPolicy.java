package com.forge.modules.contract.framework.ai;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 合同分类只补充评审主题。未配置专用清单的自定义分类沿用通用规则。 */
enum ContractReviewPolicy {
    GENERAL("", "通用", "按合同实际约定核对交付、费用、保密等事项是否适用，缺少适用依据时提示人工确认。"),
    PROCUREMENT("CG", "采购", "核对规格数量、交付、验收和付款触发条件。",
            Topic.DELIVERY, Topic.ACCEPTANCE, Topic.PAYMENT),
    SALE("XS", "销售", "核对商品规格、价格、交付验收、收款条件和售后承诺。",
            Topic.DELIVERY, Topic.ACCEPTANCE, Topic.PAYMENT),
    SERVICE("FW", "服务", "核对服务范围、交付成果、验收、费用，以及适用时的成果归属。",
            Topic.DELIVERY, Topic.ACCEPTANCE, Topic.PAYMENT, Topic.INTELLECTUAL_PROPERTY),
    EMPLOYMENT("LD", "劳动", "核对岗位地点、工作时间、报酬、履行期限与终止安排。",
            Topic.EMPLOYMENT, Topic.PAYMENT),
    CONFIDENTIALITY("BM", "保密", "核对保密信息范围、用途、例外、披露对象、保密期限和资料返还或销毁。",
            Topic.CONFIDENTIALITY),
    LOAN("JK", "借款", "核对本金、放款、利率口径、还款计划和提前还款的约定。",
            Topic.PAYMENT, Topic.LOAN_TERMS),
    LEASE("ZL", "租赁", "核对租赁物、使用用途、租金与押金、维修责任及返还条件。",
            Topic.PAYMENT, Topic.LEASE_TERMS);

    static final String VERSION = "contract-review-v1";
    private static final Set<Topic> COMMON = Set.of(Topic.SUBJECT, Topic.TERM, Topic.LIABILITY, Topic.TERMINATION, Topic.DISPUTE);

    private final String code;
    private final String label;
    private final String guidance;
    private final List<Topic> additional;

    ContractReviewPolicy(String code, String label, String guidance, Topic... additional) {
        this.code = code;
        this.label = label;
        this.guidance = guidance;
        this.additional = List.of(additional);
    }

    /** 按系统合同分类编码选择检查清单，业务名称不作为授权或分类判据。 */
    static ContractReviewPolicy fromCategory(String code) {
        String normalized = code == null ? "" : code.strip().toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(policy -> policy.code.equals(normalized)).findFirst().orElse(GENERAL);
    }

    /** 缺失类报告只能来自当前合同类型可核查的主题。其余类型相关性由已存在的正文证据证明。 */
    Set<Topic> missingTopics() {
        var topics = EnumSet.copyOf(COMMON);
        topics.addAll(additional);
        return topics;
    }

    String label() { return label; }
    String guidance() { return guidance; }

    /** 结构化报告的通用主题，便于各类合同按同一版式展示。 */
    enum Topic {
        SUBJECT("主体与标的"), TERM("权利义务与期限"), DELIVERY("交付"), ACCEPTANCE("验收"),
        PAYMENT("价款与付款"), LIABILITY("责任"), TERMINATION("解除与终止"), DISPUTE("争议解决"),
        INTELLECTUAL_PROPERTY("知识产权"), CONFIDENTIALITY("保密"), EMPLOYMENT("劳动条件"),
        LOAN_TERMS("借款条件"), LEASE_TERMS("租赁条件");

        private final String label;
        Topic(String label) { this.label = label; }
        String label() { return label; }
    }
}
