package com.forge.common.config;

import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.system.auth.security.JwtTokenProvider;
import com.forge.modules.system.dto.user.CachedUserAuth;
import com.forge.modules.system.service.LoginUserSessionService;
import com.forge.modules.system.service.UserAuthCacheService;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationWebSocketSecurityTest {

    @Test
    void subscribesOnlyToTheCurrentTenantAndCurrentUserQueues() {
        assertTrue(NotificationWebSocketSecurity.isSubscriptionAllowed(2L, "/topic/notifications/2"));
        assertTrue(NotificationWebSocketSecurity.isSubscriptionAllowed(2L, "/user/queue/notifications"));
        assertFalse(NotificationWebSocketSecurity.isSubscriptionAllowed(2L, "/topic/notifications/3"));
        assertFalse(NotificationWebSocketSecurity.isSubscriptionAllowed(2L, "/user/7/queue/notifications"));
    }

    @Test
    void authenticatesConnectAndChecksTenantOnSubscribe() {
        JwtTokenProvider tokens = mock(JwtTokenProvider.class);
        LoginUserSessionService sessions = mock(LoginUserSessionService.class);
        UserAuthCacheService users = mock(UserAuthCacheService.class);
        TenantApi tenants = mock(TenantApi.class);
        TenantProperties properties = new TenantProperties();
        properties.setEnable(true);
        var security = new NotificationWebSocketSecurity(tokens, sessions, users, tenants, properties);
        StompHeaderAccessor connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        assertThrows(AccessDeniedException.class, () -> security.preSend(message(connect), null));

        when(tokens.validateToken("test-token")).thenReturn(true);
        when(tokens.getTokenId("test-token")).thenReturn("active");
        when(sessions.getSessionTTL("active")).thenReturn(15L);
        when(tokens.getTenantId("test-token")).thenReturn(2L);
        when(tokens.getUsernameFromToken("test-token")).thenReturn("member");
        when(users.getAuth(2L, "member")).thenAnswer(invocation -> {
            assertEquals(2L, TenantContextHolder.getTenantId());
            return CachedUserAuth.builder().userId(17L).tenantId(2L).accountType(0).build();
        });

        connect.setNativeHeader("Authorization", "Bearer test-token");
        connect.setNativeHeader("X-Tenant-Id", "3");
        assertThrows(AccessDeniedException.class, () -> security.preSend(message(connect), null));
        connect.setNativeHeader("X-Tenant-Id", "2");
        security.preSend(message(connect), null);
        assertEquals("17", connect.getUser().getName());
        verify(tenants).validTenant(2L);
        assertNull(TenantContextHolder.getTenantId());

        StompHeaderAccessor subscription = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        subscription.setUser(connect.getUser());
        subscription.setDestination("/topic/notifications/3");
        assertThrows(AccessDeniedException.class, () -> security.preSend(message(subscription), null));
        subscription.setDestination("/topic/notifications/2");
        assertNotNull(security.preSend(message(subscription), null));
    }

    private org.springframework.messaging.Message<byte[]> message(StompHeaderAccessor headers) {
        headers.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }
}
