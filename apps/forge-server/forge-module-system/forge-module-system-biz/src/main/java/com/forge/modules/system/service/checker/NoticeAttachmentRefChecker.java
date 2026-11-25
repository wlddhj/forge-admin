package com.forge.modules.system.service.checker;

import com.forge.modules.system.constant.AttachmentBizTypes;
import com.forge.modules.system.entity.SysAttachment;
import com.forge.modules.system.entity.SysNotice;
import com.forge.modules.system.mapper.SysNoticeMapper;
import com.forge.modules.system.service.spi.AttachmentRefChecker;
import com.forge.modules.system.service.spi.AttachmentAccessChecker;
import com.forge.framework.security.utils.SecurityHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 公告附件引用校验：附件行 bizId 指向的公告仍存活即视为被引用
 */
@Component
@RequiredArgsConstructor
public class NoticeAttachmentRefChecker implements AttachmentRefChecker, AttachmentAccessChecker {

    private final SysNoticeMapper sysNoticeMapper;

    @Override
    public String bizType() {
        return AttachmentBizTypes.NOTICE;
    }

    @Override
    public String checkReferenced(SysAttachment attachment) {
        if (attachment.getBizId() == null) {
            return null;
        }
        SysNotice notice = sysNoticeMapper.selectById(attachment.getBizId());
        return notice != null ? "公告『" + notice.getNoticeTitle() + "』" : null;
    }

    @Override
    public String checkReadDenied(SysAttachment attachment, Long userId) {
        if (attachment.getBizId() == null) {
            return Objects.equals(attachment.getUploaderId(), userId) ? null : "无权查看公告附件";
        }
        SysNotice notice = sysNoticeMapper.selectById(attachment.getBizId());
        var auth = SecurityHelper.getAuthentication();
        boolean canManage = auth != null && auth.getAuthorities().stream()
                .anyMatch(authority -> "system:notice:query".equals(authority.getAuthority()));
        return notice != null && (Integer.valueOf(1).equals(notice.getStatus()) || canManage)
                ? null : "无权查看公告附件";
    }
}
