package com.forge.modules.workflow.framework.ai.form;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.common.exception.BusinessException;
import com.forge.modules.workflow.entity.WfProcessExt;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.UUID;

/** 在流程扩展的 meta_info 保存该次部署的填表范围。表单变化或重新部署时必须重新勾选。 */
public final class WorkflowFormGrant {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String KEY = "formAssist";

    private WorkflowFormGrant() {}

    /** 唯有匹配当前部署的授权才可提示发起页开启，服务端另行比对表单版本与字段。 */
    public static String enabledVersion(WfProcessExt ext) {
        if (ext.getProcessId() == null || !Integer.valueOf(10).equals(ext.getFormType())) return null;
        try {
            var grant = metadata(ext).path(KEY);
            if (grant.path("process").asString("").equals(ext.getProcessId().toString())
                    && grant.path("fields").isArray() && !grant.path("fields").isEmpty()) {
                return grant.path("form").asString(null);
            }
        } catch (BusinessException ignored) {
            // 扩展损坏时关闭辅助入口，不影响流程列表或手填。
        }
        return null;
    }

    /** 返回当前版本允许提取的字段编码，未设置时为空。 */
    public static List<String> allowed(WfProcessExt ext, String formVersion) {
        if (!formVersion.equals(enabledVersion(ext))) return List.of();
        return JSON.convertValue(metadata(ext).get(KEY).get("fields"), new TypeReference<List<String>>() {});
    }

    /** 绑定流程、表单及本次授权。即使撤销后原样重新启用，旧预览也不能应用。 */
    public static String version(WfProcessExt ext, String formVersion) {
        return DigestUtil.sha256Hex(ext.getProcessId() + ":" + formVersion + ":" + ext.getMetaInfo());
    }

    /** 只替换本功能的配置，保留流程标题等其他元数据。 */
    public static String update(WfProcessExt ext, String formVersion, List<String> keys) {
        ObjectNode meta = metadata(ext);
        if (keys.isEmpty()) {
            meta.remove(KEY);
        } else {
            var grant = meta.putObject(KEY);
            grant.put("process", ext.getProcessId().toString());
            grant.put("form", formVersion);
            grant.put("revision", UUID.randomUUID().toString());
            var selected = grant.putArray("fields");
            keys.forEach(selected::add);
        }
        return meta.toString();
    }

    private static ObjectNode metadata(WfProcessExt ext) {
        if (ext.getMetaInfo() == null || ext.getMetaInfo().isBlank()) return JSON.createObjectNode();
        try {
            if (JSON.readTree(ext.getMetaInfo()) instanceof ObjectNode node) return node;
        } catch (RuntimeException ignored) {
            // 不以空对象覆盖损坏或格式未知的其他流程配置。
        }
        throw new BusinessException("流程扩展配置异常，请先检查流程模型");
    }
}
