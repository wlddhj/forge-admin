package com.forge.modules.system.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.IService;
import com.forge.modules.system.dto.attachment.AttachmentContent;
import com.forge.modules.system.dto.attachment.AttachmentQueryRequest;
import com.forge.modules.system.dto.attachment.AttachmentResponse;
import com.forge.modules.system.entity.SysAttachment;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.List;

/**
 * 附件服务接口
 */
public interface SysAttachmentService extends IService<SysAttachment> {

    /**
     * 分页查询附件
     */
    Page<AttachmentResponse> pageAttachments(AttachmentQueryRequest request);

    /**
     * 获取附件详情
     */
    AttachmentResponse getAttachmentDetail(Long id);

    /**
     * 按业务类型与业务ID查询附件列表
     */
    List<AttachmentResponse> listByBiz(String bizType, Long bizId);

    /**
     * 上传附件（HTTP 入口，含大小/扩展名/Magic Number 全量安全校验）
     */
    AttachmentResponse upload(MultipartFile file, String bizType, Long bizId);

    /**
     * 上传系统内部生成的内容（如合同定稿 PDF）。
     * 内容自产可信，跳过上传安全校验；流由本方法消费完毕，调用方无需关闭
     */
    AttachmentResponse upload(InputStream in, long size, String contentType, String originalName, String bizType, Long bizId);

    /**
     * 读取附件内容（按附件行内存储配置路由到对应存储），不存在或读取失败抛业务异常
     */
    byte[] loadContent(Long attachmentId);

    /**
     * 流式打开附件内容（下载代理通道）：打开即验证（存储不可达此时抛业务异常），
     * 流由调用方消费并关闭；userId 显式传入供 per-bizType 读权限校验器（AttachmentAccessChecker）判定，
     * 私有业务附件须通过对应业务校验器。
     */
    AttachmentContent openStream(Long attachmentId, Long userId);

    /** 仅供已完成业务授权的服务调用，校验附件仍归属指定业务。 */
    AttachmentContent openBusinessStream(Long attachmentId, String bizType, Long bizId);

    /** 匿名本地直链仅允许已登记的公开资源。 */
    boolean isPublicLocalAttachment(String filePath);

    /** 将本人上传的同类型临时附件提交到业务记录，保留已绑定到该记录的附件。 */
    void bindPendingAttachments(String bizType, Long bizId, List<Long> attachmentIds, Long userId);

    /**
     * 删除附件（被存活业务引用的附件将被拒绝并提示引用方）
     */
    void deleteAttachments(List<Long> ids);

    /**
     * 回收孤儿附件（白名单 bizType、未绑定 bizId、超 7 天），返回本批回收数。
     * 定时任务上下文无租户，内部跨租户扫描；逐批调用直至返回 0
     */
    int cleanupOrphanAttachments(int batchSize);
}
