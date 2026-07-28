package com.dev.lab.redis.cache;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

// Testcontainers가 Docker로 실제 Redis를 띄워준다 — 로컬에 Redis를 설치할 필요가 없다. (Docker Desktop 실행 필요)
@Testcontainers
class RedisCacheTest {

    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redisTemplate;

    @BeforeAll
    static void setUp() {
        REDIS.start();

        RedisStandaloneConfiguration redisConfig = new RedisStandaloneConfiguration(REDIS.getHost(),
                REDIS.getMappedPort(6379));
        connectionFactory = new LettuceConnectionFactory(redisConfig);
        connectionFactory.afterPropertiesSet();

        redisTemplate = new StringRedisTemplate(connectionFactory);
        redisTemplate.afterPropertiesSet();
    }

    @AfterAll
    static void tearDown() {
        connectionFactory.destroy();
        REDIS.stop();
    }

    @Test
    void TTL이_지나기_전에는_값을_조회할_수_있다() {
        SimpleCacheStore cacheStore = new SimpleCacheStore(redisTemplate);

        cacheStore.put("lab:cache:key", "hello", Duration.ofSeconds(3));
        String actual = cacheStore.get("lab:cache:key");

        System.out.println("[SimpleCacheStore] TTL 만료 전 조회값: " + actual
                + " / 남은 TTL: " + cacheStore.getExpireSeconds("lab:cache:key") + "s");

        assertThat(actual).isEqualTo("hello");
    }

    @Test
    void TTL이_지나면_값이_자동으로_삭제된다() {
        SimpleCacheStore cacheStore = new SimpleCacheStore(redisTemplate);

        cacheStore.put("lab:cache:expiring-key", "will-expire", Duration.ofSeconds(1));
        System.out.println("[SimpleCacheStore] TTL 만료 전 조회값: " + cacheStore.get("lab:cache:expiring-key"));
        assertThat(cacheStore.get("lab:cache:expiring-key")).isEqualTo("will-expire");

        Awaitility.await()
                .atMost(Duration.ofSeconds(3))
                .pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> assertThat(cacheStore.get("lab:cache:expiring-key")).isNull());

        System.out.println("[SimpleCacheStore] TTL 만료 후 조회값: " + cacheStore.get("lab:cache:expiring-key"));
    }
}
