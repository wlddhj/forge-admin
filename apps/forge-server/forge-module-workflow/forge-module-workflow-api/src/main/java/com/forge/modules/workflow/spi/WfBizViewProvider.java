package com.forge.modules.workflow.spi;

import com.forge.modules.workflow.dto.bizview.WfBizViewData;

/**
 * 业务单据视图 SPI（formType=20 业务表单的视图提供方）。
 * <p>
 * 业务模块实现本接口并注册为 Spring Bean 即完成接入：workflow 侧按
 * businessKey 前缀（{bizType}:{bizId} 约定）路由到 {@link #bizType()} 匹配的
 * Provider，经具备 workflow:instance:query 权限的代理端点透出单据只读视图。
 * Provider 须核验单据与流程实例的绑定关系。
 * <p>
 * 实现约束：实现类须做业务归属校验（租户由请求上下文经 MyBatis-Plus 租户插件
 * 自然过滤）；单据不存在或不可展示时返回 {@code null}，由 workflow 侧降级为
 * 实例变量快照兜底。
 *
 * @author forge-admin
 */
public interface WfBizViewProvider {

    /**
     * 业务类型标识（businessKey 前缀，如 "contract"、"project"）
     */
    String bizType();

    /**
     * 校验从业务列表进入审批的查看权限与最新实例绑定。未接入的模块默认关闭该入口；
     * 工作流待办页继续按实例权限调用 getBizView，不要求审批人拥有业务菜单。
     */
    default boolean canOpenApprovalEntry(String bizId, Long instanceId) {
        return false;
    }

    /**
     * 提供摘要、附件引用和预览地址。详情通过 previewUrl 指向模块只读组件，PDF 使用 pdfPreview。
     * 建议用 {@link WfBizViewData#builder()} 显式选择可见字段，
     * 按业务含义声明文本、人民币金额、日期、日期时间或整数。流程编号等实例信息由工作流统一展示，页面与打印共用字段格式。
     *
     * @param instanceId 当前查询的流程实例 ID，须与单据绑定的实例一致
     * @param bizId businessKey 冒号后的业务ID（原始字符串，由实现方解析）
     * @return 视图数据；单据不存在或不可展示返回 null
     */
    WfBizViewData getBizView(String bizId, Long instanceId);

    /**
     * 仅生成与实例绑定的单据文件。业务详情由模块自己读取，无须实现此方法。归属不符或无文件时返回 null。
     */
    default byte[] getBizPreview(String bizId, Long instanceId) {
        return null;
    }

    /**
     * 预览内容的 Content-Type（默认 application/pdf）
     */
    default String previewContentType() {
        return "application/pdf";
    }
}
