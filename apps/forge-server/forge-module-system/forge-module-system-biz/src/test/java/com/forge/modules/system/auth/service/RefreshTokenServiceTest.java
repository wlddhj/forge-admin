package com.forge.modules.system.auth.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RefreshTokenServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void verificationUsesServerStoredIdentityAndConsumptionCannotBeRepeated() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get("token_version:member")).thenReturn("1");
        var entry = new AtomicReference<String>();
        doAnswer(call -> {
            entry.set(call.getArgument(1));
            return null;
        }).when(values).set(startsWith("refresh_token:"), anyString(), eq(6000L), eq(TimeUnit.MILLISECONDS));
        when(values.get(startsWith("refresh_token:"))).thenAnswer(call -> entry.get());
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L, 0L);

        var service = new RefreshTokenService(redis);
        String token = service.generateRefreshToken("member", 17L, 2L, 6000L);

        var identity = service.verify(token);
        assertEquals(new RefreshTokenService.RefreshIdentity("member", 17L, 2L), identity);
        assertNull(service.verify(token.substring(0, token.indexOf(':')) + ":incorrect"));
        assertTrue(service.consume(token, identity));
        assertFalse(service.consume(token, identity));
        verify(redis, times(2)).execute(any(RedisScript.class), anyList(), eq(entry.get()));
    }
}
