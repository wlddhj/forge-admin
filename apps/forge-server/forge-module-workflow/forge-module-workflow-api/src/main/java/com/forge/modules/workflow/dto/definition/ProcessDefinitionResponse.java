package com.forge.modules.workflow.dto.definition;

import com.forge.modules.workflow.entity.WfCategory;
import lombok.Data;
import org.dromara.core.trans.anno.Trans;
import org.dromara.core.trans.constant.TransType;
import org.dromara.core.trans.vo.TransPojo;

import java.time.LocalDateTime;

/**
 * 流程定义响应
 *
 * @author forge-admin
 */
@Data
public class ProcessDefinitionResponse implements TransPojo {

    /**
     * 流程定义ID
     */
    private String id;

    /**
     * 流程定义Key
     */
    private String key;

    /**
     * 流程名称
     */
    private String name;

    /**
     * 版本号
     */
    private Integer version;

    /**
     * 分类ID
     */
    @Trans(type = TransType.SIMPLE, target = WfCategory.class, fields = {"categoryName"}, refs = {"categoryName"})
    private Long categoryId;

    /**
     * 分类名称
     */
    private String categoryName;

    /**
     * 部署ID
     */
    private String deploymentId;

    /**
     * 流程状态（0无效 1正常 2历史）
     */
    protected Integer processState;

    /**
     * 描述
     */
    private String description;

    /**
     * 表单Key
     */
    private String formKey;

    /**
     * 表单类型(10流程表单 20业务表单)
     */
    private Integer formType;

    /**
     * 关联表单ID
     */
    private Long formId;

    /**
     * 自动抄送策略
     */
    private Integer autoCopyStrategy;

    /**
     * 自动抄送参数
     */
    private String autoCopyParam;

    /**
     * 标题规则（${} 模板；发起弹窗实时预览与发起渲染共用）
     */
    private String titleRule;

    /** 发起范围 0全员 1指定人员 2均不可发起 */
    private Integer useScope;

    /** 发起范围人员名单JSON（用户ID数组） */
    private String useScopeUsers;

    /**
     * 资源名称
     */
    private String resourceName;

    /**
     * 流程图资源名称
     */
    private String diagramResourceName;

    /**
     * 创建时间（部署时间）
     */
    private LocalDateTime createTime;

    /**
     * 部署人名称
     */
    private String deployUserName;

    /**
     * FlowLong 流程模型 JSON 内容
     */
    private String modelJson;

    /** 允许 AI 填表的表单版本。未授权或流程重新部署后为空。 */
    private String assistFormVersion;
}
