package com.forge.modules.system.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.forge.common.utils.SecurityUtils;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.ResultCode;
import com.forge.framework.web.websocket.NotificationService;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.constant.AttachmentBizTypes;
import com.forge.modules.system.dto.attachment.AttachmentResponse;
import com.forge.modules.system.dto.notice.NoticeQueryRequest;
import com.forge.modules.system.dto.notice.NoticeRequest;
import com.forge.modules.system.dto.notice.NoticeResponse;
import com.forge.modules.system.entity.SysAttachment;
import com.forge.modules.system.entity.SysNotice;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.mapper.SysNoticeMapper;
import com.forge.modules.system.service.SysAttachmentService;
import com.forge.modules.system.service.SysNoticeService;
import com.forge.modules.system.service.SysUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 通知公告服务实现
 */
@Service
@RequiredArgsConstructor
public class SysNoticeServiceImpl extends ServiceImpl<SysNoticeMapper, SysNotice> implements SysNoticeService {

    private final SysNoticeMapper sysNoticeMapper;
    private final SysUserService sysUserService;
    private final NotificationService notificationService;
    private final TenantProperties tenantProperties;
    private final SysAttachmentService sysAttachmentService;

    private static final String ATTACHMENT_BIZ_TYPE = AttachmentBizTypes.NOTICE;

    @Override
    public Page<NoticeResponse> pageNotices(NoticeQueryRequest request) {
        Page<SysNotice> page = new Page<>(request.getPageNum(), request.getPageSize());

        LambdaQueryWrapper<SysNotice> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StrUtil.isNotBlank(request.getNoticeTitle()), SysNotice::getNoticeTitle, request.getNoticeTitle())
                .eq(request.getNoticeType() != null, SysNotice::getNoticeType, request.getNoticeType())
                .eq(request.getStatus() != null, SysNotice::getStatus, request.getStatus())
                .orderByDesc(SysNotice::getCreateTime);

        Page<SysNotice> noticePage = sysNoticeMapper.selectPage(page, wrapper);

        Page<NoticeResponse> responsePage = new Page<>();
        responsePage.setCurrent(noticePage.getCurrent());
        responsePage.setSize(noticePage.getSize());
        responsePage.setTotal(noticePage.getTotal());
        responsePage.setRecords(noticePage.getRecords().stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList()));

        return responsePage;
    }

    @Override
    public NoticeResponse getNoticeDetail(Long id) {
        SysNotice notice = getById(id);
        if (notice == null) {
            throw new BusinessException(ResultCode.DATA_NOT_FOUND);
        }
        NoticeResponse response = convertToResponse(notice);
        response.setAttachments(sysAttachmentService.listByBiz(ATTACHMENT_BIZ_TYPE, id));
        return response;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addNotice(NoticeRequest request, Long userId) {
        SysNotice notice = new SysNotice();
        BeanUtil.copyProperties(request, notice);
        save(notice);
        bindAttachments(notice.getId(), request.getAttachmentIds());

        if (Integer.valueOf(1).equals(notice.getStatus())) {
            Long tenantId = Boolean.TRUE.equals(tenantProperties.getEnable())
                    ? TenantContextHolder.getRequiredTenantId() : 1L;
            String content = notice.getNoticeContent();
            String summary = content != null && content.length() > 100 ? content.substring(0, 100) + "..." : content;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notificationService.broadcastNotice(tenantId, notice.getNoticeTitle(), summary, notice.getId());
                }
            });
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateNotice(NoticeRequest request) {
        SysNotice notice = getById(request.getId());
        if (notice == null) {
            throw new BusinessException(ResultCode.DATA_NOT_FOUND);
        }

        BeanUtil.copyProperties(request, notice);
        updateById(notice);

        // 附件差集处理：移除不再关联的附件，绑定新附件
        List<Long> newIds = request.getAttachmentIds();
        Set<Long> newIdSet = newIds == null ? Set.of() : new HashSet<>(newIds);
        List<Long> toRemove = sysAttachmentService.listByBiz(ATTACHMENT_BIZ_TYPE, notice.getId()).stream()
                .map(AttachmentResponse::getId)
                .filter(id -> !newIdSet.contains(id))
                .collect(Collectors.toList());
        if (!toRemove.isEmpty()) {
            // 先解绑再删：deleteAttachments 带引用校验，公告存活期间 bizId 绑定中的附件不可直接删
            sysAttachmentService.lambdaUpdate()
                    .set(SysAttachment::getBizId, null)
                    .in(SysAttachment::getId, toRemove)
                    .update();
            sysAttachmentService.deleteAttachments(toRemove);
        }
        bindAttachments(notice.getId(), newIds);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteNotices(Long[] ids) {
        // 先删公告行再删附件：deleteAttachments 带引用校验（公告存活则其附件视为被引用），
        // 顺序反了会被引用校验拦死；附件行 bizId 未清不影响 listByBiz 定位
        removeByIds(Arrays.asList(ids));
        for (Long id : ids) {
            List<Long> attachmentIds = sysAttachmentService.listByBiz(ATTACHMENT_BIZ_TYPE, id).stream()
                    .map(AttachmentResponse::getId)
                    .collect(Collectors.toList());
            if (!attachmentIds.isEmpty()) {
                sysAttachmentService.deleteAttachments(attachmentIds);
            }
        }
    }

    /**
     * 将附件绑定到公告（仅接管未被其他业务占用的附件，防止抢占）
     */
    private void bindAttachments(Long noticeId, List<Long> attachmentIds) {
        sysAttachmentService.bindPendingAttachments(ATTACHMENT_BIZ_TYPE, noticeId, attachmentIds,
                SecurityUtils.getCurrentUserId());
    }

    @Override
    public List<NoticeResponse> getLatestNotices(Integer limit) {
        return lambdaQuery()
                .eq(SysNotice::getStatus, 1)
                .orderByDesc(SysNotice::getCreateTime)
                .last("LIMIT " + (limit != null ? limit : 5))
                .list()
                .stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList());
    }

    private NoticeResponse convertToResponse(SysNotice notice) {
        NoticeResponse response = new NoticeResponse();
        BeanUtil.copyProperties(notice, response);

        // 获取创建者名称
        if (notice.getCreateBy() != null) {
            SysUser user = sysUserService.getById(notice.getCreateBy());
            if (user != null) {
                response.setCreateByName(user.getNickname());
            }
        }

        return response;
    }
}
