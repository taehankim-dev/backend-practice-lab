package com.dev.lab.redis.lock;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

// Testcontainers가 Docker로 실제 Redis를 띄워준다 — 로컬에 Redis를 설치할 필요가 없다. (Docker Desktop 실행 필요)
@Testcontainers
class RedissonLockTest {

    private static final int THREAD_COUNT = 100;
    private static final int INITIAL_STOCK = 100;

    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redisTemplate;
    private static RedissonClient redissonClient;

    @BeforeAll
    static void setUp() {
        REDIS.start();

        RedisStandaloneConfiguration redisConfig = new RedisStandaloneConfiguration(REDIS.getHost(),
                REDIS.getMappedPort(6379));
        connectionFactory = new LettuceConnectionFactory(redisConfig);
        connectionFactory.afterPropertiesSet();

        redisTemplate = new StringRedisTemplate(connectionFactory);
        redisTemplate.afterPropertiesSet();

        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        redissonClient = Redisson.create(config);
    }

    @AfterAll
    static void tearDown() {
        redissonClient.shutdown();
        connectionFactory.destroy();
        REDIS.stop();
    }

    @Test
    void 분산_락_미적용_시_동시_차감으로_재고가_정확히_0이_되지_않는다() throws InterruptedException {
        StockService stockService = new StockService(redisTemplate);
        stockService.initStock(INITIAL_STOCK);

        runConcurrently(THREAD_COUNT, stockService::decreaseWithoutLock);

        int actual = stockService.getStock();
        System.out.println("[StockService] 기대 재고: 0 / 실제 재고: " + actual);

        // get-then-set 사이에 다른 스레드가 끼어들어 일부 차감이 유실된다.
        assertThat(actual).isNotEqualTo(0);
    }

    @Test
    void Redisson_분산_락_적용_시_재고가_정확히_0으로_차감된다() throws InterruptedException {
        RedissonLockStockService stockService = new RedissonLockStockService(redisTemplate, redissonClient);
        stockService.initStock(INITIAL_STOCK);

        long start = System.currentTimeMillis();
        runConcurrently(THREAD_COUNT, stockService::decreaseWithLock);
        long elapsed = System.currentTimeMillis() - start;

        int actual = stockService.getStock();
        System.out.println("[RedissonLockStockService] 기대 재고: 0 / 실제 재고: " + actual
                + " / 분산 락 처리 소요 시간: " + elapsed + "ms");

        assertThat(actual).isEqualTo(0);
    }

    private void runConcurrently(int threadCount, Runnable task) throws InterruptedException {
        ExecutorService executorService = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            executorService.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    task.run();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await();
        startLatch.countDown();
        doneLatch.await(30, TimeUnit.SECONDS);
        executorService.shutdown();
    }
}
