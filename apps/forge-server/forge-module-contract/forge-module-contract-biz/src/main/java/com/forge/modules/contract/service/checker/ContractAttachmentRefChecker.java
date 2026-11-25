package com.forge.modules.contract.service.checker;

import com.forge.modules.contract.entity.CtContract;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.system.constant.AttachmentBizTypes;
import com.forge.modules.system.entity.SysAttachment;
import com.forge.modules.system.service.spi.AttachmentRefChecker;
import com.forge.modules.system.service.spi.AttachmentAccessChecker;
import com.forge.framework.security.utils.SecurityHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 合同定稿附件引用校验：附件行 bizId 指向的合同仍存活即视为被引用
 */
@Component
@RequiredArgsConstructor
public class ContractAttachmentRefChecker implements AttachmentRefChecker, AttachmentAccessChecker {

    private final CtContractMapper ctContractMapper;

    @Override
    public String bizType() {
        return AttachmentBizTypes.CONTRACT;
    }

    @Override
    public String checkReferenced(SysAttachment attachment) {
        if (attachment.getBizId() == null) {
            return null;
        }
        CtContract contract = ctContractMapper.selectById(attachment.getBizId());
        return contract != null ? "合同『" + contract.getContractNo() + "』" : null;
    }

    @Override
    public String checkReadDenied(SysAttachment attachment, Long userId) {
        CtContract contract = attachment.getBizId() == null ? null : ctContractMapper.selectById(attachment.getBizId());
        return contract != null && Objects.equals(contract.getPdfAttachmentId(), attachment.getId())
                && hasContractReadAuthority() ? null : "无权查看合同附件";
    }

    private boolean hasContractReadAuthority() {
        var auth = SecurityHelper.getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(authority -> "contract:contract:list".equals(authority.getAuthority())
                        || "contract:contract:preview".equals(authority.getAuthority()));
    }
}
