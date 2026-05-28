package com.lepetitdumarche.config;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.hibernate6.Hibernate6Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * RedisConfig — Configuration du cache Redis.
 *
 * Clés utilisées (Story 1.2):
 *   vendor:{vendorId}:catalogue         → VendorCatalogue JSON (TTL 1h)
 *   vendor:{vendorId}:pricing_rules     → règles de prix (TTL 1h)
 *
 * Fallback: si Redis KO → fallback PostgreSQL direct (Chaos H1)
 * Snapshot session: pricing rules snapshotées par session (Chaos H5)
 */
@Configuration
@EnableCaching
public class RedisConfig {

    /**
     * ObjectMapper configuré pour la sérialisation Redis JSON.
     * DefaultTyping activé pour désérialiser les types polymorphiques correctement.
     */
    @Bean
    public ObjectMapper redisObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.registerModule(new Hibernate6Module()
                .configure(Hibernate6Module.Feature.FORCE_LAZY_LOADING, false)
                .configure(Hibernate6Module.Feature.SERIALIZE_IDENTIFIER_FOR_LAZY_NOT_LOADED_OBJECTS, true));
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        mapper.activateDefaultTyping(
            mapper.getPolymorphicTypeValidator(),
            ObjectMapper.DefaultTyping.NON_FINAL,
            JsonTypeInfo.As.PROPERTY
        );
        return mapper;
    }

    /**
     * Sérialiseur JSON pour Redis — utilise l'ObjectMapper configuré.
     */
    @Bean
    public GenericJackson2JsonRedisSerializer redisSerializer(ObjectMapper redisObjectMapper) {
        return new GenericJackson2JsonRedisSerializer(redisObjectMapper);
    }

    /**
     * Configuration par défaut du cache Redis.
     * TTL 1h, prefix "lepetit:", pas de mise en cache des null.
     */
    @Bean
    public RedisCacheConfiguration defaultCacheConfiguration(GenericJackson2JsonRedisSerializer redisSerializer) {
        return RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofHours(1))
                .disableCachingNullValues()
                .prefixCacheNameWith("lepetit:")
                .serializeKeysWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(redisSerializer));
    }

    /**
     * Cache manager avec TTLs par cache nommé.
     * vendor-catalogue: 1h | vendor-pricing-rules: 1h | client-profiles: 30min
     */
    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory,
                                          RedisCacheConfiguration defaultCacheConfiguration,
                                          GenericJackson2JsonRedisSerializer redisSerializer) {
        Map<String, RedisCacheConfiguration> cacheConfigurations = new HashMap<>();

        // Catalogue vendeur — TTL 1h (invalidation manuelle sur mise à jour admin)
        cacheConfigurations.put("vendor-catalogue", defaultCacheConfiguration
                .entryTtl(Duration.ofHours(1)));

        // Pricing rules — TTL 1h (snapshot session = clé distincte avec TTL 30min)
        cacheConfigurations.put("vendor-pricing-rules", defaultCacheConfiguration
                .entryTtl(Duration.ofHours(1)));

        // Profils clients — TTL 30min
        cacheConfigurations.put("client-profiles", defaultCacheConfiguration
                .entryTtl(Duration.ofMinutes(30)));

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaultCacheConfiguration)
                .withInitialCacheConfigurations(cacheConfigurations)
                .build();
    }

    /**
     * RedisTemplate générique pour opérations manuelles (snapshot session, etc.)
     */
    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory,
                                                        GenericJackson2JsonRedisSerializer redisSerializer) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(redisSerializer);
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setHashValueSerializer(redisSerializer);
        template.afterPropertiesSet();
        return template;
    }
}
