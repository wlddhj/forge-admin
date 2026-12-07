package com.forge.framework.redis.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 跨租户共享缓存清单单元测试（租户开闸前置 T9）：
 * fileConfig（共享表）不再被租户前缀烘焙；yml ignore-caches 可增配。
 */
class CacheIgnoreCachesTest {

    @Test
    @DisplayName("默认共享清单含 fileConfig（sys_file_config 为 ignore-tables 共享表）")
    void defaultIgnoreCachesShouldContainFileConfig() {
        var ignore = CacheConfig.resolveIgnoreCaches(List.of());
        assertTrue(ignore.contains("fileConfig"), "fileConfig 不得被租户前缀化");
        assertTrue(ignore.contains("userAuth"));
        assertTrue(ignore.contains("dictData"));
    }

    @Test
    @DisplayName("共享 Redis 的不同应用使用独立字典键，逻辑缓存名保持稳定")
    void dictionaryCacheKeysUseApplicationNamespace() {
        var config = new CacheConfig();
        var factory = mock(RedisConnectionFactory.class);
        for (String application : List.of("forge-admin", "other-admin")) {
            var manager = assertInstanceOf(TenantRedisCacheManager.class,
                    config.cacheManager(factory, List.of(), application));
            manager.afterPropertiesSet();
            for (String cacheName : List.of("dictData", "dictType")) {
                var cache = assertInstanceOf(RedisCache.class, manager.getCache(cacheName));
                assertEquals(cacheName, cache.getName());
                assertEquals(application + ":" + cacheName + "::",
                        cache.getCacheConfiguration().getKeyPrefixFor(cacheName));
            }
            var auth = assertInstanceOf(RedisCache.class, manager.getCache("userAuth"));
            assertEquals("userAuth::", auth.getCacheConfiguration().getKeyPrefixFor("userAuth"));
        }
    }

    @Test
    @DisplayName("yml 配置可增配共享缓存名（并集语义）")
    void configuredCachesShouldMerge() {
        var ignore = CacheConfig.resolveIgnoreCaches(List.of(" myExtra ", ""));
        assertTrue(ignore.contains("myExtra"));
        assertTrue(ignore.contains("fileConfig"), "增配不覆盖默认清单");
        assertFalse(ignore.contains(""));
    }
}
