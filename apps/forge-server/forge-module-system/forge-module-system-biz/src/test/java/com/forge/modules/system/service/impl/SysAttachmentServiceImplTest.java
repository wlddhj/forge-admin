package com.forge.modules.system.service.impl;

import com.forge.common.exception.BusinessException;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.forge.modules.system.auth.util.FileUploadValidator;
import com.forge.modules.system.entity.SysAttachment;
import com.forge.modules.system.entity.SysFileConfig;
import com.forge.common.utils.UserContext;
import com.forge.modules.system.dto.attachment.AttachmentContent;
import com.forge.modules.system.mapper.SysAttachmentMapper;
import com.forge.modules.system.service.SysFileConfigService;
import com.forge.modules.system.service.spi.AttachmentAccessChecker;
import com.forge.modules.system.service.spi.AttachmentRefChecker;
import com.forge.modules.system.service.storage.LocalStorageClient;
import org.junit.jupiter.api.AfterEach;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 流式上传共核与 loadContent 的 local 存储真文件路径验证
 */
class SysAttachmentServiceImplTest {

    @TempDir
    Path tempDir;

    private SysAttachmentMapper attachmentMapper;
    private SysFileConfigService fileConfigService;
    private FileUploadValidator validator;
    private SysAttachmentServiceImpl service;

    @BeforeEach
    void setUp() {
        attachmentMapper = mock(SysAttachmentMapper.class);
        fileConfigService = mock(SysFileConfigService.class);
        validator = mock(FileUploadValidator.class);
        service = new SysAttachmentServiceImpl(attachmentMapper, fileConfigService,
                validator, List.of(new LocalStorageClient(new ServerProperties())), List.of(), List.of());
        service.initClientMap();
    }

    @AfterEach
    void clearContext() {
        UserContext.clear();
    }

    private SysFileConfig localConfig() {
        SysFileConfig config = new SysFileConfig();
        config.setId(7L);
        config.setStorageType("local");
        config.setBasePath(tempDir.toString());
        return config;
    }

    @Test
    void streamUploadWritesFileAndRecord() {
        doReturn(localConfig()).when(fileConfigService).getDefaultConfig();
        doReturn(1).when(attachmentMapper).insert(any(SysAttachment.class));

        byte[] content = "定稿PDF内容".getBytes();
        service.upload(new ByteArrayInputStream(content), content.length, "application/pdf",
                "contract-1.pdf", "contract", 1L);

        ArgumentCaptor<SysAttachment> captor = ArgumentCaptor.forClass(SysAttachment.class);
        verify(attachmentMapper).insert(captor.capture());
        SysAttachment saved = captor.getValue();
        assertThat(saved.getOriginalName()).isEqualTo("contract-1.pdf");
        assertThat(saved.getFileSize()).isEqualTo(content.length);
        assertThat(saved.getFileType()).isEqualTo("application/pdf");
        assertThat(saved.getFileExtension()).isEqualTo("pdf");
        assertThat(saved.getStorageType()).isEqualTo("local");
        assertThat(saved.getFileConfigId()).isEqualTo(7L);
        assertThat(saved.getBizType()).isEqualTo("contract");
        assertThat(saved.getBizId()).isEqualTo(1L);
        assertThat(saved.getUploaderName()).isEqualTo("system");
        // 物理文件已落 basePath/yyyy/MM/dd/uuid.pdf
        assertThat(Files.exists(Path.of(saved.getFilePath()))).isTrue();
        assertThat(saved.getFileUrl()).endsWith(".pdf");
    }

    @Test
    void multipartUploadRejectsValidationError() {
        when(validator.validate(any())).thenReturn("不允许的文件类型：exe");
        var file = spy(org.springframework.web.multipart.MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);

        assertThatThrownBy(() -> service.upload(file, "avatar", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许的文件类型");
    }

    @Test
    void loadContentReadsLocalFile() throws Exception {
        Path file = tempDir.resolve("legacy.pdf");
        Files.write(file, "bytes".getBytes());
        SysAttachment attachment = new SysAttachment();
        attachment.setId(9L);
        attachment.setStorageType("local");
        attachment.setFilePath(file.toString());
        doReturn(attachment).when(attachmentMapper).selectById(9L);

        assertThat(service.loadContent(9L)).isEqualTo("bytes".getBytes());
    }

    @Test
    void loadContentMissingAttachmentRejected() {
        doReturn(null).when(attachmentMapper).selectById(404L);
        assertThatThrownBy(() -> service.loadContent(404L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("附件不存在");
    }

    @Test
    void loadContentLocalFileMissingRejected() {
        SysAttachment attachment = new SysAttachment();
        attachment.setId(10L);
        attachment.setStorageType("local");
        attachment.setFilePath(tempDir.resolve("not-exist.pdf").toString());
        doReturn(attachment).when(attachmentMapper).selectById(10L);

        assertThatThrownBy(() -> service.loadContent(10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("读取附件内容失败");
    }

    @Test
    void uploadUsesAuthenticatedIdentityWithoutLookingUpAccountInTargetTenant() {
        doReturn(localConfig()).when(fileConfigService).getDefaultConfig();
        doReturn(1).when(attachmentMapper).insert(any(SysAttachment.class));

        UserContext user = new UserContext();
        user.setUserId(3L);
        user.setNickname("张三");
        UserContext.set(user);

        byte[] content = "x".getBytes();
        service.upload(new ByteArrayInputStream(content), content.length, "text/plain", "a.txt", null, null);

        ArgumentCaptor<SysAttachment> captor = ArgumentCaptor.forClass(SysAttachment.class);
        verify(attachmentMapper).insert(captor.capture());
        assertThat(captor.getValue().getUploaderId()).isEqualTo(3L);
        assertThat(captor.getValue().getUploaderName()).isEqualTo("张三");
    }

    @Test
    void deleteBlockedWhenReferenced() {
        AttachmentRefChecker checker = mock(AttachmentRefChecker.class);
        when(checker.bizType()).thenReturn("notice");
        when(checker.checkReferenced(any(SysAttachment.class))).thenReturn("公告『放假通知』");
        SysAttachmentServiceImpl guarded = new SysAttachmentServiceImpl(attachmentMapper,
                fileConfigService, validator, List.of(), List.of(checker), List.of());
        guarded.initClientMap();

        SysAttachment noticeAttachment = new SysAttachment();
        noticeAttachment.setId(1L);
        noticeAttachment.setOriginalName("通知附件.pdf");
        noticeAttachment.setBizType("notice");
        doReturn(List.of(noticeAttachment)).when(attachmentMapper).selectBatchIds(List.of(1L));

        assertThatThrownBy(() -> guarded.deleteAttachments(List.of(1L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("公告『放假通知』");
        verify(attachmentMapper, never()).deleteById(1L);
    }

    @Test
    void deleteProceedsWhenCheckerPasses() {
        AttachmentRefChecker checker = mock(AttachmentRefChecker.class);
        when(checker.bizType()).thenReturn("notice");
        when(checker.checkReferenced(any(SysAttachment.class))).thenReturn(null);
        SysAttachmentServiceImpl guarded = new SysAttachmentServiceImpl(attachmentMapper,
                fileConfigService, validator, List.of(), List.of(checker), List.of());
        guarded.initClientMap();

        SysAttachment noticeAttachment = new SysAttachment();
        noticeAttachment.setId(2L);
        noticeAttachment.setOriginalName("通知附件.pdf");
        noticeAttachment.setBizType("notice");
        noticeAttachment.setStorageType("local");
        doReturn(List.of(noticeAttachment)).when(attachmentMapper).selectBatchIds(List.of(2L));

        guarded.deleteAttachments(List.of(2L));
        verify(attachmentMapper).deleteById(2L);
    }

    @Test
    void openStreamReadsLocalFile() throws Exception {
        Path file = tempDir.resolve("open.pdf");
        Files.write(file, "stream-bytes".getBytes());
        SysAttachment attachment = new SysAttachment();
        attachment.setId(11L);
        attachment.setUploaderId(1L);
        attachment.setOriginalName("开放附件.pdf");
        attachment.setFileType("application/pdf");
        attachment.setFileSize((long) "stream-bytes".getBytes().length);
        attachment.setStorageType("local");
        attachment.setFilePath(file.toString());
        doReturn(attachment).when(attachmentMapper).selectById(11L);

        AttachmentContent content = service.openStream(11L, 1L);
        assertThat(new String(content.stream().readAllBytes())).isEqualTo("stream-bytes");
        assertThat(content.fileName()).isEqualTo("开放附件.pdf");
        assertThat(content.contentType()).isEqualTo("application/pdf");
        assertThat(content.fileSize()).isEqualTo((long) "stream-bytes".getBytes().length);
    }

    @Test
    void openStreamMissingAttachmentRejected() {
        doReturn(null).when(attachmentMapper).selectById(404L);
        assertThatThrownBy(() -> service.openStream(404L, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("附件不存在");
    }

    @Test
    void openStreamCheckerDenied() {
        AttachmentAccessChecker checker = mock(AttachmentAccessChecker.class);
        when(checker.bizType()).thenReturn("contract");
        when(checker.checkReadDenied(any(SysAttachment.class), any())).thenReturn("仅合同参与方可下载");
        SysAttachmentServiceImpl guarded = new SysAttachmentServiceImpl(attachmentMapper,
                fileConfigService, validator, List.of(new LocalStorageClient(new ServerProperties())),
                List.of(), List.of(checker));
        guarded.initClientMap();

        SysAttachment attachment = new SysAttachment();
        attachment.setId(12L);
        attachment.setBizType("contract");
        attachment.setStorageType("local");
        doReturn(attachment).when(attachmentMapper).selectById(12L);

        assertThatThrownBy(() -> guarded.openStream(12L, 9L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("附件不存在");
    }

    @Test
    void openStreamCheckerPassesFallsThroughToStorage() throws Exception {
        AttachmentAccessChecker checker = mock(AttachmentAccessChecker.class);
        when(checker.bizType()).thenReturn("contract");
        when(checker.checkReadDenied(any(SysAttachment.class), any())).thenReturn(null);
        SysAttachmentServiceImpl guarded = new SysAttachmentServiceImpl(attachmentMapper,
                fileConfigService, validator, List.of(new LocalStorageClient(new ServerProperties())),
                List.of(), List.of(checker));
        guarded.initClientMap();

        Path file = tempDir.resolve("checker-pass.pdf");
        Files.write(file, "ok".getBytes());
        SysAttachment attachment = new SysAttachment();
        attachment.setId(13L);
        attachment.setBizType("contract");
        attachment.setStorageType("local");
        attachment.setFilePath(file.toString());
        doReturn(attachment).when(attachmentMapper).selectById(13L);

        AttachmentContent content = guarded.openStream(13L, 1L);
        assertThat(new String(content.stream().readAllBytes())).isEqualTo("ok");
    }
    @Test
    void privateAttachmentWithoutCheckerIsDeniedAndDoesNotExposeDirectUrl() {
        SysAttachment attachment = new SysAttachment();
        attachment.setId(14L);
        attachment.setBizType("ai_document");
        attachment.setFileUrl("https://example.test/file");
        attachment.setFilePath("/data/doc");
        attachment.setUploaderId(1L);
        doReturn(attachment).when(attachmentMapper).selectById(14L);

        assertThatThrownBy(() -> service.openStream(14L, 1L)).isInstanceOf(BusinessException.class);
        assertThat(service.getAttachmentDetail(14L).getFileUrl()).isNull();
        assertThat(service.getAttachmentDetail(14L).getFilePath()).isNull();
    }
    @Test
    void pendingAttachmentMustBelongToRequestedBusinessAfterBinding() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysAttachment.class);
        doReturn(0L).when(attachmentMapper).selectCount(any());

        assertThatThrownBy(() -> service.bindPendingAttachments("notice", 9L, List.of(14L), 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不可关联");
    }

    @Test
    void rollbackRemovesPhysicalFileAndCommitRetainsIt() {
        doReturn(localConfig()).when(fileConfigService).getDefaultConfig();
        doReturn(1).when(attachmentMapper).insert(any(SysAttachment.class));

        Path rolledBack = uploadWithTransactionResult(TransactionSynchronization.STATUS_ROLLED_BACK);
        Path committed = uploadWithTransactionResult(TransactionSynchronization.STATUS_COMMITTED);

        assertThat(rolledBack).doesNotExist();
        assertThat(committed).exists();
    }

    @Test
    void standaloneInsertFailureRemovesPhysicalFile() {
        doReturn(localConfig()).when(fileConfigService).getDefaultConfig();
        when(attachmentMapper.insert(any(SysAttachment.class))).thenThrow(new IllegalStateException("insert failed"));

        assertThatThrownBy(() -> service.upload(new ByteArrayInputStream(new byte[]{1}), 1L,
                "application/pdf", "archive.pdf", "contract", 3L)).hasMessage("insert failed");

        ArgumentCaptor<SysAttachment> row = ArgumentCaptor.forClass(SysAttachment.class);
        verify(attachmentMapper).insert(row.capture());
        assertThat(Path.of(row.getValue().getFilePath())).doesNotExist();
    }

    private Path uploadWithTransactionResult(int completionStatus) {
        var storagePath = new AtomicReference<Path>();
        when(attachmentMapper.insert(any(SysAttachment.class))).thenAnswer(invocation -> {
            SysAttachment row = invocation.getArgument(0);
            Path path = Path.of(row.getFilePath());
            assertThat(path).exists();
            storagePath.set(path);
            return 1;
        });
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.upload(new ByteArrayInputStream(new byte[]{1}), 1L,
                    "application/pdf", "archive.pdf", "contract", 3L);
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(synchronization -> synchronization.afterCompletion(completionStatus));
            return storagePath.get();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
