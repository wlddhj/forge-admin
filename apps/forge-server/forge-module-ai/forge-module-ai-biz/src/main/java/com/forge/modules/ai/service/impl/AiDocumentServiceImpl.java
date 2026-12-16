package com.forge.modules.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.request.DocumentQueryRequest;
import com.forge.modules.ai.dto.request.DocumentSummaryRequest;
import com.forge.modules.system.constant.AttachmentBizTypes;
import com.forge.modules.system.dto.attachment.AttachmentResponse;
import com.forge.modules.ai.dto.response.DocumentResponse;
import com.forge.modules.ai.entity.AiDocument;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.enums.DocumentStatus;
import com.forge.modules.ai.mapper.AiDocumentMapper;
import com.forge.modules.ai.service.AiDocumentService;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AiModelService;
import com.forge.modules.ai.service.DocumentParser;
import com.forge.modules.ai.service.DocumentSummarizer;
import com.forge.modules.system.entity.SysAttachment;
import com.forge.modules.system.service.SysAttachmentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * AI文档服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiDocumentServiceImpl implements AiDocumentService {

    private final DocumentParser documentParser;
    private final DocumentSummarizer documentSummarizer;
    private final AiModelResolver modelResolver;
    private final AiDocumentMapper documentMapper;
    private final SysAttachmentService attachmentService;
    private final AiModelService modelService;

    @Override
    public IPage<DocumentResponse> pageDocument(DocumentQueryRequest request) {
        Page<AiDocument> page = new Page<>(request.getPageNum(), request.getPageSize());
        LambdaQueryWrapper<AiDocument> wrapper = new LambdaQueryWrapper<>();

        if (request.getFileName() != null && !request.getFileName().isEmpty()) {
            wrapper.like(AiDocument::getFileName, request.getFileName());
        }

        if (request.getStatus() != null) {
            wrapper.eq(AiDocument::getStatus, request.getStatus());
        }

        // 列表与详情采用相同的归属口径。普通用户提交的筛选值不得扩大查询范围。
        boolean administrator = SecurityHelper.isAdmin();
        Long queryUserId = administrator ? request.getUserId() : SecurityHelper.getCurrentUserId();
        if (!administrator && queryUserId == null) {
            throw new BusinessException(403, "缺少文档查询身份");
        }
        wrapper.eq(queryUserId != null, AiDocument::getUserId, queryUserId);
        wrapper.select(AiDocument::getId, AiDocument::getAttachmentId, AiDocument::getFileName,
                AiDocument::getStatus, AiDocument::getErrorMessage, AiDocument::getCreateTime,
                AiDocument::getUpdateTime);

        wrapper.orderByDesc(AiDocument::getCreateTime);

        Page<AiDocument> result = documentMapper.selectPage(page, wrapper);
        return result.convert(doc -> {
            SysAttachment attachment = doc.getAttachmentId() != null
                ? attachmentService.getById(doc.getAttachmentId()) : null;
            return toDocumentResponse(doc, attachment);
        });
    }

    /** 重新解析已有附件，解析期间及失败后均不允许知识库读取。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public DocumentResponse parseDocument(Long documentId, String filePath) {
        AiDocument document = documentId != null ? documentMapper.selectById(documentId) : null;
        if (document == null) {
            DocumentResponse response = new DocumentResponse();
            response.setStatus(DocumentStatus.FAILED.getCode());
            response.setErrorMessage("文档不存在");
            return response;
        }

        document.setStatus(DocumentStatus.PROCESSING.getCode());
        documentMapper.updateById(document);

        // 优先取附件本地文件；入参 filePath 作为兜底（兼容历史调用）
        byte[] bytes = readAttachmentBytes(document.getAttachmentId(), filePath);
        if (bytes == null) {
            markParseFailure(document, "无法读取文档文件，仅支持本地存储附件的解析");
        } else {
            applyParseResult(document, bytes);
        }

        SysAttachment attachment = document.getAttachmentId() != null
            ? attachmentService.getById(document.getAttachmentId()) : null;
        return toDocumentResponse(document, attachment);
    }

    /** 新上传的文件立即解析，已有文档则仅重置为处理中。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public DocumentResponse parseDocumentFile(Long documentId, MultipartFile file) {
        AiDocument document = null;

        if (documentId == null) {
            AttachmentResponse attachment = attachmentService.upload(file, AttachmentBizTypes.AI_DOCUMENT, null);

            document = new AiDocument();
            document.setUserId(SecurityHelper.getCurrentUserId());
            document.setAttachmentId(attachment.getId());
            document.setFileName(attachment.getOriginalName());
            document.setStatus(DocumentStatus.PROCESSING.getCode());
            documentMapper.insert(document);
            documentId = document.getId();

            try {
                applyParseResult(document, file.getBytes());
            } catch (Exception e) {
                markParseFailure(document, e.getMessage());
            }
        } else {
            document = documentMapper.selectById(documentId);
            if (document != null) {
                document.setStatus(DocumentStatus.PROCESSING.getCode());
                documentMapper.updateById(document);
            }
        }

        SysAttachment attachment = document != null && document.getAttachmentId() != null
            ? attachmentService.getById(document.getAttachmentId()) : null;
        return document != null ? toDocumentResponse(document, attachment) : null;
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DocumentResponse generateSummary(Long documentId) {
        AiDocument document = requireOwnedDocument(documentId);
        if (document.getContent() == null || document.getContent().isEmpty()) {
            throw new BusinessException("文档内容为空，无法生成摘要");
        }

        AiModelConfig defaultModel = modelService.getDefaultModel();
        if (defaultModel == null) {
            throw new BusinessException("请先配置默认AI模型");
        }

        DocumentResponse response = documentSummarizer.summarize(document.getContent(), "brief", 500, defaultModel);

        if (!DocumentStatus.COMPLETED.getCode().equals(response.getStatus())) {
            throw new BusinessException(response.getErrorMessage());
        }
        saveSummary(document, response);

        SysAttachment attachment = document.getAttachmentId() != null
            ? attachmentService.getById(document.getAttachmentId()) : null;
        return toDocumentResponse(document, attachment);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DocumentResponse summarize(DocumentSummaryRequest request) {
        AiDocument document = request.getDocumentId() == null ? null : requireOwnedDocument(request.getDocumentId());
        ChatRequest resolveRequest = new ChatRequest();
        resolveRequest.setModelName(request.getModelName());
        AiModelConfig modelConfig = modelResolver.resolve(resolveRequest);
        if (modelConfig == null) {
            DocumentResponse response = new DocumentResponse();
            response.setStatus(DocumentStatus.FAILED.getCode());
            response.setErrorMessage("没有可用的模型配置，请先在模型管理中启用模型");
            return response;
        }

        DocumentResponse response = documentSummarizer.summarize(
                request.getText(), request.getStyle(), request.getMaxLength(), modelConfig);

        if (document != null && DocumentStatus.COMPLETED.getCode().equals(response.getStatus())) {
            saveSummary(document, response);
        }

        return response;
    }


    @Override
    public DocumentResponse getDocument(Long documentId) {
        AiDocument document = requireOwnedDocument(documentId);

        SysAttachment attachment = null;
        if (document.getAttachmentId() != null) {
            attachment = attachmentService.getById(document.getAttachmentId());
        }
        return toDocumentResponse(document, attachment);
    }

    @Override
    @Transactional
    public void deleteDocument(Long documentId) {
        AiDocument document = requireOwnedDocument(documentId);
        // 先删文档行再删附件：deleteAttachments 带引用校验（存活文档的附件视为被引用），
        // 顺序反了会被引用校验拦死
        documentMapper.deleteById(documentId);
        if (document.getAttachmentId() != null) {
            attachmentService.deleteAttachments(List.of(document.getAttachmentId()));
        }
    }

    /**
     * 文档归属校验：非管理员仅可读/删/摘要本人上传的文档；不存在/无权统一按 404 拒绝。
     */
    private AiDocument requireOwnedDocument(Long documentId) {
        AiDocument document = documentMapper.selectById(documentId);
        if (document == null
                || !(SecurityHelper.isAdmin()
                        || Objects.equals(document.getUserId(), SecurityHelper.getCurrentUserId()))) {
            throw new BusinessException(404, "文档不存在");
        }
        return document;
    }

    /** 模型调用结束后只更新摘要列。条件更新防止覆盖运行期间更新过的正文。 */
    private void saveSummary(AiDocument document, DocumentResponse response) {
        int updated = documentMapper.update(null, new LambdaUpdateWrapper<AiDocument>()
                .eq(AiDocument::getId, document.getId())
                .eq(document.getUpdateTime() != null, AiDocument::getUpdateTime, document.getUpdateTime())
                .set(AiDocument::getSummary, response.getSummary())
                .set(AiDocument::getModelName, response.getModelName()));
        if (updated == 0) {
            throw new BusinessException("文档已更新，请重新生成摘要");
        }
        document.setSummary(response.getSummary());
        document.setModelName(response.getModelName());
    }

    /** 解析成功后才标记为已完成，知识库的绑定、检索和引用校验均依赖该状态。 */
    private void applyParseResult(AiDocument document, byte[] bytes) {
        try {
            String content = documentParser.parse(bytes, document.getFileName());
            document.setStatus(DocumentStatus.COMPLETED.getCode());
            document.setContent(content);
            document.setErrorMessage(null);
        } catch (IllegalArgumentException e) {
            markParseFailure(document, e.getMessage());
            return;
        }
        documentMapper.updateById(document);
    }

    private void markParseFailure(AiDocument document, String errorMessage) {
        document.setStatus(DocumentStatus.FAILED.getCode());
        document.setErrorMessage(errorMessage);
        documentMapper.updateById(document);
    }

    private byte[] readAttachmentBytes(Long attachmentId, String fallbackPath) {
        try {
            if (attachmentId != null) {
                // 统一走附件服务按存储配置读取（local/minio/oss/cos 均可），不再直读本地盘
                return attachmentService.loadContent(attachmentId);
            }
            if (fallbackPath != null) {
                return readLocalFile(fallbackPath);
            }
        } catch (Exception e) {
            log.warn("读取附件文件失败: {}", e.getMessage());
        }
        return null;
    }

    /**
     * 仅作 legacy 兜底：早期文档无 attachment_id、file_path 直存本地路径的存量数据
     */
    private byte[] readLocalFile(String filePath) throws Exception {
        Path path = Path.of(filePath);
        if (!path.isAbsolute()) {
            path = Path.of(System.getProperty("user.dir"), filePath);
        }
        return Files.readAllBytes(path);
    }

    private DocumentResponse toDocumentResponse(AiDocument document, SysAttachment attachment) {
        DocumentResponse response = new DocumentResponse();
        response.setId(document.getId());
        response.setFileName(document.getFileName());
        if (attachment != null) {
            response.setFileType(attachment.getFileExtension());
            response.setFileSize(attachment.getFileSize());
        }
        response.setContent(document.getContent());
        response.setSummary(document.getSummary());
        response.setModelName(document.getModelName());
        response.setStatus(document.getStatus());
        response.setErrorMessage(document.getErrorMessage());
        response.setCreateTime(document.getCreateTime());
        response.setUpdateTime(document.getUpdateTime());
        return response;
    }
}