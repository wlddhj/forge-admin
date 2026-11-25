package com.forge.modules.workflow.service.checker;

import com.forge.modules.system.constant.AttachmentBizTypes;
import com.forge.modules.system.entity.SysAttachment;
import com.forge.modules.system.service.spi.AttachmentRefChecker;
import com.forge.modules.system.service.spi.AttachmentAccessChecker;
import com.forge.modules.workflow.entity.WfApprovalComment;
import com.forge.modules.workflow.mapper.WfApprovalCommentMapper;
import com.forge.modules.workflow.framework.instance.WfInstanceAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Objects;

/**
 * 审批评论附件引用校验：附件行 bizId 指向的评论仍存活即视为被引用
 */
@Component
@RequiredArgsConstructor
public class WfCommentAttachmentRefChecker implements AttachmentRefChecker, AttachmentAccessChecker {

    private final WfApprovalCommentMapper wfApprovalCommentMapper;
    private final WfInstanceAccessService instanceAccessService;

    @Override
    public String bizType() {
        return AttachmentBizTypes.WF_COMMENT;
    }

    @Override
    public String checkReferenced(SysAttachment attachment) {
        if (attachment.getBizId() == null) {
            return null;
        }
        WfApprovalComment comment = wfApprovalCommentMapper.selectById(attachment.getBizId());
        return comment != null ? "审批评论（#" + comment.getId() + "）" : null;
    }

    @Override
    public String checkReadDenied(SysAttachment attachment, Long userId) {
        if (attachment.getBizId() == null) {
            return Objects.equals(attachment.getUploaderId(), userId) ? null : "无权查看审批附件";
        }
        WfApprovalComment comment = wfApprovalCommentMapper.selectById(attachment.getBizId());
        return comment != null && comment.getAttachmentIds() != null
                && Arrays.stream(comment.getAttachmentIds().split(",")).anyMatch(attachment.getId().toString()::equals)
                && instanceAccessService.isParticipant(comment.getProcessInstanceId(), userId)
                ? null : "无权查看审批附件";
    }
}
