package com.forge.modules.workflow.service.bizview;

import com.aizuda.bpm.engine.QueryService;
import com.aizuda.bpm.engine.entity.FlwHisInstance;
import com.aizuda.bpm.engine.entity.FlwInstance;
import com.forge.common.exception.BusinessException;
import com.forge.modules.system.dto.attachment.AttachmentResponse;
import com.forge.modules.system.service.SysAttachmentService;
import com.forge.modules.workflow.dto.bizview.WfBizViewData;
import com.forge.modules.workflow.dto.bizview.WfBizViewField;
import com.forge.modules.workflow.dto.bizview.WfBizViewResponse;
import com.forge.modules.workflow.spi.WfBizViewProvider;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 业务单据视图组装服务（formType=20 业务表单的透出通道）。
 * <p>
 * businessKey 按约定 {bizType}:{bizId} 解析后路由到 {@link WfBizViewProvider}，
 * 管理端通过 workflow:instance:query 授权，实例和业务单据按租户查询。
 * Provider 缺失、单据不存在或实现异常时，视图返回 available=false，
 * 由前端使用实例变量快照。
 *
 * @author forge-admin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfBizViewService {

    private final List<WfBizViewProvider> providers;
    private final QueryService queryService;
    private final SysAttachmentService sysAttachmentService;

    private final Map<String, WfBizViewProvider> providerMap = new HashMap<>();

    @PostConstruct
    void initProviderMap() {
        for (WfBizViewProvider provider : providers) {
            WfBizViewProvider previous = providerMap.put(provider.bizType(), provider);
            if (previous != null) {
                throw new IllegalStateException("业务单据视图 SPI 的 bizType 重复: " + provider.bizType()
                        + "（" + previous.getClass().getName() + " 与 " + provider.getClass().getName() + "）");
            }
        }
    }

    /** 业务入口必须回到单据所属模块核对当前绑定，避免重提后旧列表把人带到上一次审批。 */
    public boolean canOpenApprovalEntry(String businessKey, Long instanceId) {
        int separator = businessKey == null ? -1 : businessKey.indexOf(':');
        if (separator <= 0 || separator == businessKey.length() - 1) {
            return false;
        }
        WfBizViewProvider provider = providerMap.get(businessKey.substring(0, separator));
        return provider != null && provider.canOpenApprovalEntry(businessKey.substring(separator + 1), instanceId);
    }

    /** 从已核验的待办绑定读取业务摘要。每次都复核单据权限，不加载附件、预览或变量快照。 */
    public List<WfBizViewField> reviewFields(String businessKey, Long instanceId) {
        if (!canOpenApprovalEntry(businessKey, instanceId)) return List.of();
        int separator = businessKey.indexOf(':');
        var provider = providerMap.get(businessKey.substring(0, separator));
        var data = provider.getBizView(businessKey.substring(separator + 1), instanceId);
        return data == null || data.getFields() == null ? List.of() : data.getFields();
    }

    public void validateExternalBusinessKey(String businessKey) {
        if (businessKey == null) {
            return;
        }
        int separator = businessKey.indexOf(':');
        if (separator > 0 && providerMap.containsKey(businessKey.substring(0, separator))) {
            throw new BusinessException(400, "请通过业务模块提交审批");
        }
    }

    /**
     * 按实例绑定读取审批摘要和预览地址，详情页和文件都在用户打开预览时才加载。
     */
    public WfBizViewResponse getBizView(String instanceIdStr, Long userId) {
        Long instanceId = requireInstanceId(instanceIdStr, userId);
        BizKey bizKey = resolveBizKey(instanceId);
        if (bizKey == null) {
            return unavailable();
        }
        WfBizViewProvider provider = providerMap.get(bizKey.bizType());
        if (provider == null) {
            return unavailable();
        }
        WfBizViewData data;
        try {
            data = provider.getBizView(bizKey.bizId(), instanceId);
        } catch (Exception e) {
            log.warn("业务单据视图 SPI 异常，降级为快照兜底: bizType={}, bizId={}", bizKey.bizType(), bizKey.bizId(), e);
            return unavailable();
        }
        if (data == null) {
            return unavailable();
        }

        WfBizViewResponse response = new WfBizViewResponse();
        response.setAvailable(true);
        response.setBizType(bizKey.bizType());
        response.setBizId(bizKey.bizId());
        response.setTitle(data.getTitle());
        response.setFields(data.getFields() == null ? List.of() : data.getFields());
        response.setPreviewUrl(data.getPreviewUrl());
        response.setPreviewEnabled(data.isPreviewEnabled());
        response.setPreviewContentType(data.isPreviewEnabled() ? provider.previewContentType() : null);
        response.setAttachments(loadAttachments(data));
        return response;
    }

    /**
     * 为已登录用户获取流程实例绑定的单据预览字节流
     *
     * @throws BusinessException 404 该流程无业务单据视图或不支持预览
     */
    public BizPreviewPayload getBizPreview(String instanceIdStr, Long userId) {
        Long instanceId = requireInstanceId(instanceIdStr, userId);
        BizKey bizKey = resolveBizKey(instanceId);
        WfBizViewProvider provider = bizKey == null ? null : providerMap.get(bizKey.bizType());
        if (provider == null) {
            throw new BusinessException(404, "该流程无业务单据视图");
        }
        byte[] content = provider.getBizPreview(bizKey.bizId(), instanceId);
        if (content == null || content.length == 0) {
            throw new BusinessException(404, "该单据不支持预览");
        }
        return new BizPreviewPayload(content, provider.previewContentType());
    }

    /**
     * 为已登录用户下载流程实例绑定的单据附件，附件须属于该单据的 attachmentRef 范围
     *
     * @throws BusinessException 404 附件不属于该单据或不存在
     */
    public AttachmentPayload downloadAttachment(String instanceIdStr, Long attachmentId, Long userId) {
        Long instanceId = requireInstanceId(instanceIdStr, userId);
        BizKey bizKey = resolveBizKey(instanceId);
        WfBizViewProvider provider = bizKey == null ? null : providerMap.get(bizKey.bizType());
        if (provider == null) {
            throw new BusinessException(404, "该流程无业务单据视图");
        }
        WfBizViewData data;
        try {
            data = provider.getBizView(bizKey.bizId(), instanceId);
        } catch (Exception e) {
            log.warn("业务单据视图 SPI 异常: bizType={}, bizId={}", bizKey.bizType(), bizKey.bizId(), e);
            throw new BusinessException(404, "该流程无业务单据视图");
        }
        if (data == null || data.getAttachmentRef() == null) {
            throw new BusinessException(404, "该单据无附件");
        }
        AttachmentResponse target = sysAttachmentService.listByBiz(
                        data.getAttachmentRef().getBizType(), data.getAttachmentRef().getBizId()).stream()
                .filter(a -> attachmentId.equals(a.getId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "附件不存在或不属于该单据"));
        return new AttachmentPayload(sysAttachmentService.openBusinessStream(attachmentId,
                data.getAttachmentRef().getBizType(), data.getAttachmentRef().getBizId()).stream(),
                target.getOriginalName(), target.getFileType());
    }

    /** 解析实例 ID 并确认登录身份，具体授权由管理端权限和单据归属校验负责。 */
    private Long requireInstanceId(String instanceIdStr, Long userId) {
        Long instanceId;
        try {
            instanceId = Long.parseLong(instanceIdStr);
        } catch (NumberFormatException e) {
            throw new BusinessException(400, "流程实例ID格式错误");
        }
        if (userId == null) {
            throw new BusinessException(401, "未获取到当前用户信息");
        }
        return instanceId;
    }

    /**
     * 解析实例 businessKey；实例不存在抛 404，businessKey 缺失/格式不合法返回 null（降级）
     */
    private BizKey resolveBizKey(Long instanceId) {
        FlwInstance instance = queryService.getInstance(instanceId);
        String businessKey;
        if (instance != null) {
            businessKey = instance.getBusinessKey();
        } else {
            FlwHisInstance hisInstance = queryService.getHistInstance(instanceId);
            if (hisInstance == null) {
                throw new BusinessException(404, "流程实例不存在");
            }
            businessKey = hisInstance.getBusinessKey();
        }
        if (businessKey == null || businessKey.isBlank()) {
            return null;
        }
        int separatorIndex = businessKey.indexOf(':');
        if (separatorIndex <= 0 || separatorIndex == businessKey.length() - 1) {
            log.warn("businessKey 不符合 {{bizType}}:{{bizId}} 约定: {}", businessKey);
            return null;
        }
        return new BizKey(businessKey.substring(0, separatorIndex), businessKey.substring(separatorIndex + 1));
    }

    private List<WfBizViewResponse.AttachmentItem> loadAttachments(WfBizViewData data) {
        if (data.getAttachmentRef() == null) {
            return List.of();
        }
        return sysAttachmentService.listByBiz(
                        data.getAttachmentRef().getBizType(), data.getAttachmentRef().getBizId()).stream()
                .map(a -> {
                    WfBizViewResponse.AttachmentItem item = new WfBizViewResponse.AttachmentItem();
                    item.setId(a.getId());
                    item.setName(a.getOriginalName());
                    item.setSize(a.getFileSize());
                    item.setExtension(a.getFileExtension());
                    return item;
                })
                .toList();
    }

    private WfBizViewResponse unavailable() {
        WfBizViewResponse response = new WfBizViewResponse();
        response.setAvailable(false);
        return response;
    }

    /** businessKey 解析结果（{bizType}:{bizId}） */
    private record BizKey(String bizType, String bizId) {
    }

    /** 单据预览载荷 */
    public record BizPreviewPayload(byte[] content, String contentType) {
    }

    /** 附件下载载荷（流式：由调用方响应链消费并关闭，打开阶段已验证可读） */
    public record AttachmentPayload(InputStream content, String fileName, String contentType) {
    }
}
