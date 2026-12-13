package com.rafaga.backend.tenant.infrastructure.config;

import com.rafaga.backend.tenant.infrastructure.cache.RedisCacheErrorHandler;
import java.time.Duration;
import java.util.Map;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

@Configuration(proxyBeanMethods = false)
@EnableCaching(order = Ordered.LOWEST_PRECEDENCE - 10)
public class TenantCacheConfiguration implements CachingConfigurer {
    private static final String PREFIX = "rafaga:";

    @Bean
    CacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        BasicPolymorphicTypeValidator typeValidator = BasicPolymorphicTypeValidator.builder()
                .allowIfSubType("com.rafaga.backend.")
                .allowIfSubType("java.math.")
                .allowIfSubType("java.time.")
                .allowIfSubType("java.util.")
                .build();
        RedisCacheConfiguration defaults = RedisCacheConfiguration.defaultCacheConfig()
                .disableCachingNullValues()
                .computePrefixWith(cacheName -> PREFIX + cacheName + ":")
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(
                        GenericJacksonJsonRedisSerializer.builder()
                                .enableDefaultTyping(typeValidator)
                                .build()));

        Map<String, RedisCacheConfiguration> caches = Map.ofEntries(
                Map.entry("tenants", defaults.entryTtl(Duration.ofMinutes(10))),
                Map.entry("feature-flags", defaults.entryTtl(Duration.ofMinutes(5))),
                Map.entry("products", defaults.entryTtl(Duration.ofMinutes(10))),
                Map.entry("categories", defaults.entryTtl(Duration.ofMinutes(10))),
                Map.entry("storefront-products", defaults.entryTtl(Duration.ofMinutes(5))),
                Map.entry("storefront-categories", defaults.entryTtl(Duration.ofMinutes(5))),
                Map.entry("storefront-product-lists", defaults.entryTtl(Duration.ofMinutes(3))),
                Map.entry("tenant-settings", defaults.entryTtl(Duration.ofMinutes(15))),
                Map.entry("tenant-branding", defaults.entryTtl(Duration.ofMinutes(15))),
                Map.entry("product-images", defaults.entryTtl(Duration.ofMinutes(10))),
                Map.entry("product-availability", defaults.entryTtl(Duration.ofSeconds(30))));

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaults)
                .withInitialCacheConfigurations(caches)
                .transactionAware()
                .build();
    }

    @Override
    @Bean
    public CacheErrorHandler errorHandler() {
        return new RedisCacheErrorHandler();
    }
}
