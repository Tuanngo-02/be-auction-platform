package com.auction.system.config;

import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.Slf4jLogConsumer;

@TestConfiguration(proxyBeanMethods = false)
public class RedisTestContainer {

    private static final String REDIS_SERVER_PROPERTY = "jhipster.cache.redis.server";

    private static final GenericContainer REDIS_CONTAINER = new GenericContainer("redis:8.10.1")
        .withExposedPorts(6379)
        .withLogConsumer(new Slf4jLogConsumer(LoggerFactory.getLogger(RedisTestContainer.class)))
        .withReuse(true);

    @Bean
    GenericContainer redisContainer() {
        return REDIS_CONTAINER;
    }

    @Bean
    DynamicPropertyRegistrar redisProperties(GenericContainer redisContainer) {
        return registry -> registry.add(REDIS_SERVER_PROPERTY, RedisTestContainer::redisUrl);
    }

    /**
     * Cho test chạy server thật ({@code webEnvironment = RANDOM_PORT}) gọi từ {@code @DynamicPropertySource}:
     * khi đó Tomcat (và Redisson qua filter/JPA) được khởi tạo trước bean {@link DynamicPropertyRegistrar} ở trên,
     * nên Redisson sẽ kết nối nhầm localhost:6379 nếu chỉ dựa vào bean đó.
     */
    public static void registerRedisProperties(DynamicPropertyRegistry registry) {
        REDIS_CONTAINER.start();
        registry.add(REDIS_SERVER_PROPERTY, RedisTestContainer::redisUrl);
    }

    private static String redisUrl() {
        return "redis://" + REDIS_CONTAINER.getHost() + ":" + REDIS_CONTAINER.getMappedPort(6379);
    }
}
