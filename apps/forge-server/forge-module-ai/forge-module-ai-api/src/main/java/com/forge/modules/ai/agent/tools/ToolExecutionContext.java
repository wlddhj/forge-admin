package com.forge.modules.ai.agent.tools;

/**
 * 工具执行上下文，由服务端在进入模型前固定，供跨线程工具做数据归属校验。
 *
 * @param userId 发起人，既有系统任务可为空或 0
 * @param tenantId 当前租户，单租户部署可以为空
 * @param source 业务调用来源，旧运行模式可以为空
 * @param resourceType 业务资源类型，旧运行模式可以为空
 * @param resourceId 已授权的资源标识，由业务服务绑定
 */
public record ToolExecutionContext(Long userId, Long tenantId, String source, String resourceType,
                                   String resourceId) {

    /** 定时任务/系统触发的无用户上下文 */
    public static final ToolExecutionContext UNRESTRICTED = new ToolExecutionContext(null);

    /** 兼容现有仅依赖用户身份的工具。 */
    public ToolExecutionContext(Long userId) {
        this(userId, null, null, null, null);
    }

    /** 根据原有对话或系统任务的发起人构造上下文。 */
    public static ToolExecutionContext of(Long userId) {
        return of(userId, null);
    }

    /** 根据对话运行记录和请求租户绑定发起人，不接受模型传入的身份。 */
    public static ToolExecutionContext of(Long userId, Long tenantId) {
        return userId == null || userId <= 0 ? UNRESTRICTED
                : new ToolExecutionContext(userId, tenantId, null, null, null);
    }

    /** 当前上下文是否禁止访问目标用户的私有数据。 */
    public boolean limitedToUser(Long targetUserId) {
        return userId != null && userId > 0 && !userId.equals(targetUserId);
    }

    /** 当前上下文是否包含有效的用户身份。 */
    public boolean hasUser() {
        return userId != null && userId > 0;
    }
}
