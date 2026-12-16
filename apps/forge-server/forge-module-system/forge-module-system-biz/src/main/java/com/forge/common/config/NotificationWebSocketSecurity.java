package com.forge.common.config;

import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.system.auth.security.JwtTokenProvider;
import com.forge.modules.system.dto.user.CachedUserAuth;
import com.forge.modules.system.service.LoginUserSessionService;
import com.forge.modules.system.service.UserAuthCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.security.Principal;
import java.util.Objects;

@Configuration
@RequiredArgsConstructor
class NotificationWebSocketSecurity implements WebSocketMessageBrokerConfigurer, ChannelInterceptor {

    private final JwtTokenProvider tokens;
    private final LoginUserSessionService sessions;
    private final UserAuthCacheService users;
    private final TenantApi tenants;
    private final TenantProperties tenantProperties;

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(this);
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor headers = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (headers == null || headers.getCommand() == null) {
            return message;
        }
        switch (headers.getCommand()) {
            case CONNECT, STOMP -> headers.setUser(authenticate(
                    headers.getFirstNativeHeader("Authorization"),
                    headers.getFirstNativeHeader("X-Tenant-Id")));
            case SUBSCRIBE -> {
                if (!(headers.getUser() instanceof NotificationPrincipal user)
                        || !isSubscriptionAllowed(user.tenantId(), headers.getDestination())) {
                    throw new AccessDeniedException("无权订阅通知");
                }
            }
            case SEND -> throw new AccessDeniedException("仅服务端可以发送通知");
            default -> {
                // 客户端退订及断开连接由 STOMP 处理。
            }
        }
        return message;
    }

    private NotificationPrincipal authenticate(String authorization, String requestedTenant) {
        try {
            if (authorization == null || !authorization.startsWith("Bearer ")) {
                throw new AccessDeniedException("请先登录");
            }
            String token = authorization.substring(7);
            if (!tokens.validateToken(token)) {
                throw new AccessDeniedException("登录已过期");
            }
            Long ttl = sessions.getSessionTTL(tokens.getTokenId(token));
            Long accountTenant = tokens.getTenantId(token);
            if (ttl == null || ttl <= 0 || accountTenant == null) {
                throw new AccessDeniedException("登录已过期");
            }

            CachedUserAuth user;
            Long previousTenant = TenantContextHolder.getTenantId();
            boolean previousIgnore = TenantContextHolder.isIgnore();
            try {
                TenantContextHolder.setTenantId(accountTenant);
                TenantContextHolder.setIgnore(false);
                user = users.getAuth(accountTenant, tokens.getUsernameFromToken(token));
            } finally {
                TenantContextHolder.setTenantId(previousTenant);
                TenantContextHolder.setIgnore(previousIgnore);
            }
            if (user == null || user.getUserId() == null || !Objects.equals(accountTenant, user.getTenantId())) {
                throw new AccessDeniedException("用户不可用");
            }

            Long tenantId = 1L;
            if (Boolean.TRUE.equals(tenantProperties.getEnable())) {
                tenantId = requestedTenant == null ? accountTenant : Long.valueOf(requestedTenant);
                if (!Objects.equals(accountTenant, tenantId) && !UserContext.isPlatformAccount(user.getAccountType())) {
                    throw new AccessDeniedException("无权访问该租户");
                }
                tenants.validTenant(tenantId);
            }
            return new NotificationPrincipal(user.getUserId(), tenantId);
        } catch (RuntimeException e) {
            throw new AccessDeniedException("通知连接认证失败", e);
        }
    }

    static boolean isSubscriptionAllowed(Long tenantId, String destination) {
        return "/user/queue/notifications".equals(destination)
                || ("/topic/notifications/" + tenantId).equals(destination);
    }

    private record NotificationPrincipal(Long userId, Long tenantId) implements Principal {
        @Override
        public String getName() {
            return userId.toString();
        }
    }
}
