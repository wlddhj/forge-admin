package com.forge.modules.workflow.dto.bizview;

import lombok.Data;

import java.util.List;

/**
 * 业务单据视图响应（审批抽屉/流程详情通用渲染）
 *
 * @author forge-admin
 */
@Data
public class WfBizViewResponse {

    /** 是否有可用的业务单据视图（false 时前端降级为实例变量快照兜底） */
    private boolean available;

    /** 业务类型（businessKey 前缀） */
    private String bizType;

    /** 业务ID（原始字符串） */
    private String bizId;

    /** 单据标题 */
    private String title;

    /** 结构化字段列表 */
    private List<WfBizViewField> fields;

    /** 模块声明的站内只读详情页或实例 PDF 地址。不能根据摘要字段或附件列表推断。 */
    private String previewUrl;

    /** 附件清单（经代理端点下载） */
    private List<AttachmentItem> attachments;

    /** 是否支持文件预览，保留旧版 PDF 提供方的调用方式。 */
    private boolean previewEnabled;

    /** 文件预览的 Content-Type，业务详情页面不提供该字段。 */
    private String previewContentType;

    /**
     * 附件清单项
     */
    @Data
    public static class AttachmentItem {

        /** 附件ID（代理下载端点入参） */
        private Long id;

        /** 原始文件名 */
        private String name;

        /** 文件大小（字节） */
        private Long size;

        /** 扩展名 */
        private String extension;
    }
}
