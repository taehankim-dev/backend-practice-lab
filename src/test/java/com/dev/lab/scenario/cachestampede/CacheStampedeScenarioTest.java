package com.dev.lab.scenario.cachestampede;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.awaitility.Awaitility;
import org.redisson.Redisson;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.dev.lab.scenario.cachestampede.ProductCacheKeys.cacheKey;
import static com.dev.lab.scenario.cachestampede.ProductCacheKeys.refreshLockKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spring 컨텍스트 없이 Redis(Testcontainers)와 가짜 DB만으로 구성한다 — 전역 설정이 끼어들 여지가 없다.
 * RedisCacheTest와 같은 방식으로 컨테이너를 띄운다(Docker Desktop 실행 필요).
 */
@Testcontainers
class CacheStampedeScenarioTest {

    private static final int THREAD_COUNT = 50;
    private static final Long PRODUCT_ID = 1L;

    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redisTemplate;
    private static RedissonClient redissonClient;

    private FakeProductDb fakeProductDb;
    private ExecutorService refreshExecutor;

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
        config.useSingleServer().setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        redissonClient = Redisson.create(config);
    }

    @AfterAll
    static void tearDown() {
        redissonClient.shutdown();
        connectionFactory.destroy();
        REDIS.stop();
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        // 백그라운드 갱신이 남아 있으면 키를 지운 뒤에 캐시를 다시 채울 수 있으므로, executor를 먼저 끝낸다.
        if (refreshExecutor != null) {
            refreshExecutor.shutdownNow();
            refreshExecutor.awaitTermination(5, TimeUnit.SECONDS);
            refreshExecutor = null;
        }
        redisTemplate.delete(cacheKey(PRODUCT_ID));
        redisTemplate.delete(refreshLockKey(PRODUCT_ID));
    }

    @Test
    void 락_없이_캐시_미스가_겹치면_DB_조회가_중복으로_발생한다() throws InterruptedException {
        fakeProductDb = new FakeProductDb(THREAD_COUNT);
        NoLockProductCacheService service = new NoLockProductCacheService(redisTemplate, fakeProductDb);

        runConcurrently(THREAD_COUNT, () -> service.getProduct(PRODUCT_ID));

        System.out.println("[NoLockProductCacheService] DB 조회 횟수: " + fakeProductDb.getLoadCount());

        // 캐시가 비어있는 순간 여러 스레드가 전부 미스를 겪고 각자 DB로 간다 (Cache Stampede).
        assertThat(fakeProductDb.getLoadCount()).isGreaterThan(1);
    }

    @Test
    void 분산_락을_적용하면_캐시_미스여도_DB_조회는_정확히_1번만_발생한다() throws InterruptedException {
        fakeProductDb = new FakeProductDb(THREAD_COUNT);
        DistributedLockProductCacheService service =
                new DistributedLockProductCacheService(redisTemplate, redissonClient, fakeProductDb);
        ConcurrentLinkedQueue<ProductDetail> results = new ConcurrentLinkedQueue<>();

        runConcurrently(THREAD_COUNT, () -> results.add(service.getProduct(PRODUCT_ID)));

        System.out.println("[DistributedLockProductCacheService] DB 조회 횟수: " + fakeProductDb.getLoadCount()
                + " / 응답 수: " + results.size());

        // 락을 얻은 한 요청만 DB로 가고, 나머지는 락 해제 후 캐시에서 값을 받는다.
        assertThat(fakeProductDb.getLoadCount()).isEqualTo(1);
        assertThat(results).hasSize(THREAD_COUNT);
        assertThat(results).allMatch(product -> "fresh".equals(product.name()));
    }

    @Test
    void 논리_만료된_값은_기다리지_않고_즉시_반환하고_갱신은_백그라운드에서_한_번만_일어난다() {
        fakeProductDb = new FakeProductDb(1);
        refreshExecutor = Executors.newSingleThreadExecutor();
        StaleWhileRevalidateProductCacheService service = new StaleWhileRevalidateProductCacheService(
                redisTemplate, redissonClient, fakeProductDb, refreshExecutor);
        seedCache(new CachedProduct(new ProductDetail(PRODUCT_ID, "stale"), System.currentTimeMillis() - 1_000));

        ProductDetail immediate = service.getProduct(PRODUCT_ID);

        // 갱신을 기다리지 않고 오래된 값이 바로 돌아와야 한다.
        assertThat(immediate.name()).isEqualTo("stale");

        // 백그라운드 갱신이 끝나면 캐시가 새 데이터로 바뀌어 있어야 한다.
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .ignoreExceptions()
                .untilAsserted(() -> assertThat(readCachedName()).isEqualTo("fresh"));

        assertThat(fakeProductDb.getLoadCount()).isEqualTo(1);
    }

    @Test
    void 다른_인스턴스가_갱신_락을_쥐고_있으면_기다리지_않고_오래된_값을_반환하고_DB는_건드리지_않는다() {
        fakeProductDb = new FakeProductDb(1);
        refreshExecutor = Executors.newSingleThreadExecutor();
        StaleWhileRevalidateProductCacheService service = new StaleWhileRevalidateProductCacheService(
                redisTemplate, redissonClient, fakeProductDb, refreshExecutor);
        seedCache(new CachedProduct(new ProductDetail(PRODUCT_ID, "stale"), System.currentTimeMillis() - 1_000));

        // 다른 서버 인스턴스가 이미 갱신 중이라고 가정하고, 같은 락을 테스트가 먼저 쥔다.
        RLock otherInstanceLock = redissonClient.getLock(refreshLockKey(PRODUCT_ID));
        otherInstanceLock.lock(30, TimeUnit.SECONDS);
        try {
            ProductDetail immediate = service.getProduct(PRODUCT_ID);

            assertThat(immediate.name()).isEqualTo("stale");
            // 락을 못 얻었으므로 갱신 자체가 시작되지 않아야 한다.
            assertThat(fakeProductDb.getLoadCount()).isZero();
        } finally {
            otherInstanceLock.unlock();
        }
    }

    @Test
    void SWR_콜드_스타트로_저장한_키는_논리_만료보다_오래_살아있어야_한다() {
        fakeProductDb = new FakeProductDb(1);
        refreshExecutor = Executors.newSingleThreadExecutor();
        StaleWhileRevalidateProductCacheService service = new StaleWhileRevalidateProductCacheService(
                redisTemplate, redissonClient, fakeProductDb, refreshExecutor);

        service.getProduct(PRODUCT_ID);

        Long physicalTtlSeconds = redisTemplate.getExpire(cacheKey(PRODUCT_ID), TimeUnit.SECONDS);
        System.out.println("[StaleWhileRevalidateProductCacheService] 콜드 스타트 후 물리 TTL: " + physicalTtlSeconds + "s");

        // 물리 TTL이 논리 만료(60초)와 같으면 60초 뒤 키가 사라져서, 오래된 값을 줄 수 없게 된다.
        assertThat(physicalTtlSeconds).isGreaterThan(60);
    }

    @Test
    void SWR_갱신_작업은_락을_얻은_뒤_캐시가_이미_갱신됐으면_DB를_다시_조회하지_않는다() throws Exception {
        fakeProductDb = new FakeProductDb(1);
        refreshExecutor = Executors.newSingleThreadExecutor();
        StaleWhileRevalidateProductCacheService service = new StaleWhileRevalidateProductCacheService(
                redisTemplate, redissonClient, fakeProductDb, refreshExecutor);
        seedCache(new CachedProduct(new ProductDetail(PRODUCT_ID, "stale"), System.currentTimeMillis() - 1_000));

        // 단일 스레드 executor를 게이트로 먼저 막아, 갱신 작업이 전부 쌓인 뒤에 실행되게 만든다.
        CountDownLatch gate = new CountDownLatch(1);
        refreshExecutor.submit(() -> {
            try {
                gate.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        // 같은 stale 값을 세 번 읽으면 갱신 작업이 세 개 제출된다.
        for (int i = 0; i < 3; i++) {
            assertThat(service.getProduct(PRODUCT_ID).name()).isEqualTo("stale");
        }

        gate.countDown();
        // 단일 스레드 executor는 FIFO라서, 이 마커 작업이 끝났다는 건 앞선 갱신 작업 세 개가 모두 끝났다는 뜻이다.
        refreshExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);

        System.out.println("[StaleWhileRevalidateProductCacheService] 갱신 작업 3개 후 DB 조회 횟수: "
                + fakeProductDb.getLoadCount());
        // 첫 작업이 캐시를 갱신한 뒤의 나머지 두 작업은 DB를 다시 건드리면 안 된다.
        assertThat(fakeProductDb.getLoadCount()).isEqualTo(1);
    }

    @Test
    void 분산_락을_제시간에_못_얻으면_락_없이_DB를_조회하지_않고_예외를_던진다() throws Exception {
        fakeProductDb = new FakeProductDb(1);
        DistributedLockProductCacheService service =
                new DistributedLockProductCacheService(redisTemplate, redissonClient, fakeProductDb);

        try (AutoCloseable ignored = holdRefreshLockElsewhere()) {
            assertThatThrownBy(() -> service.getProduct(PRODUCT_ID))
                    .isInstanceOf(IllegalStateException.class);
        }

        assertThat(fakeProductDb.getLoadCount()).isZero();
    }

    @Test
    void SWR_콜드_스타트에서_락을_못_얻으면_락_없이_DB를_조회하지_않고_예외를_던진다() throws Exception {
        fakeProductDb = new FakeProductDb(1);
        refreshExecutor = Executors.newSingleThreadExecutor();
        StaleWhileRevalidateProductCacheService service = new StaleWhileRevalidateProductCacheService(
                redisTemplate, redissonClient, fakeProductDb, refreshExecutor);

        try (AutoCloseable ignored = holdRefreshLockElsewhere()) {
            assertThatThrownBy(() -> service.getProduct(PRODUCT_ID))
                    .isInstanceOf(IllegalStateException.class);
        }

        assertThat(fakeProductDb.getLoadCount()).isZero();
    }

    // 같은 키의 락을 다른 서버 인스턴스 역할의 스레드가 쥐고 있는 상황을 만든다.
    // Redisson 락은 획득한 스레드만 재진입할 수 있으므로, 테스트 스레드가 아닌 별도 스레드가 쥐어야 한다.
    // close()를 호출하면 락을 풀고 그 스레드를 정리한다.
    private AutoCloseable holdRefreshLockElsewhere() throws InterruptedException {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService otherInstance = Executors.newSingleThreadExecutor();
        otherInstance.submit(() -> {
            RLock lock = redissonClient.getLock(refreshLockKey(PRODUCT_ID));
            lock.lock(30, TimeUnit.SECONDS);
            try {
                locked.countDown();
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        });
        locked.await();
        return () -> {
            release.countDown();
            otherInstance.shutdown();
            otherInstance.awaitTermination(5, TimeUnit.SECONDS);
        };
    }

    @Test
    void SWR_콜드_스타트에_동시_요청이_몰려도_DB_조회는_1번만_일어난다() throws InterruptedException {
        fakeProductDb = new FakeProductDb(THREAD_COUNT);
        refreshExecutor = Executors.newSingleThreadExecutor();
        StaleWhileRevalidateProductCacheService service = new StaleWhileRevalidateProductCacheService(
                redisTemplate, redissonClient, fakeProductDb, refreshExecutor);
        ConcurrentLinkedQueue<ProductDetail> results = new ConcurrentLinkedQueue<>();

        runConcurrently(THREAD_COUNT, () -> results.add(service.getProduct(PRODUCT_ID)));

        System.out.println("[StaleWhileRevalidateProductCacheService] 콜드 스타트 DB 조회 횟수: "
                + fakeProductDb.getLoadCount() + " / 응답 수: " + results.size());

        // 캐시가 비어 있으면 기다릴 수밖에 없으므로, 락을 얻은 한 요청만 DB로 가야 한다.
        assertThat(fakeProductDb.getLoadCount()).isEqualTo(1);
        assertThat(results).hasSize(THREAD_COUNT);
        assertThat(results).allMatch(product -> "fresh".equals(product.name()));
    }

    @Test
    void SWR_갱신_중_DB_조회가_실패하면_에러를_로그로_남기고_락을_풀고_오래된_값을_유지한다() throws Exception {
        fakeProductDb = new FakeProductDb(1);
        refreshExecutor = Executors.newSingleThreadExecutor();
        StaleWhileRevalidateProductCacheService service = new StaleWhileRevalidateProductCacheService(
                redisTemplate, redissonClient, fakeProductDb, refreshExecutor);
        seedCache(new CachedProduct(new ProductDetail(PRODUCT_ID, "stale"), System.currentTimeMillis() - 1_000));

        Logger logger = (Logger) LoggerFactory.getLogger(StaleWhileRevalidateProductCacheService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            fakeProductDb.failNextLoad();
            assertThat(service.getProduct(PRODUCT_ID).name()).isEqualTo("stale");
            awaitRefreshTasks();

            // 실패가 조용히 사라지면 안 된다.
            assertThat(appender.list).anyMatch(event -> event.getLevel() == Level.ERROR);
            // 실패 후에도 락은 풀려 있어야 한다.
            assertThat(redissonClient.getLock(refreshLockKey(PRODUCT_ID)).isLocked()).isFalse();
            // 실패했으니 캐시 값은 그대로 오래된 값이어야 한다.
            assertThat(readCachedName()).isEqualTo("stale");

            // 락이 풀렸으므로, 다음 요청에서 갱신이 다시 성공해야 한다.
            assertThat(service.getProduct(PRODUCT_ID).name()).isEqualTo("stale");
            awaitRefreshTasks();
            assertThat(readCachedName()).isEqualTo("fresh");
        } finally {
            logger.detachAppender(appender);
        }
    }

    // 단일 스레드 executor는 FIFO라서, 마커 작업이 끝났다는 건 앞서 제출된 갱신 작업이 모두 끝났다는 뜻이다.
    private void awaitRefreshTasks() throws Exception {
        refreshExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    private void seedCache(CachedProduct cached) {
        redisTemplate.opsForValue().set(cacheKey(PRODUCT_ID), ProductCacheKeys.encode(cached),
                ProductCacheKeys.PHYSICAL_TTL_LONG);
    }

    private String readCachedName() {
        return ProductCacheKeys.decode(redisTemplate.opsForValue().get(cacheKey(PRODUCT_ID))).data().name();
    }

    private void runConcurrently(int taskCount, Runnable task) throws InterruptedException {
        ExecutorService executorService = Executors.newFixedThreadPool(taskCount);
        CountDownLatch readyLatch = new CountDownLatch(taskCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(taskCount);

        for (int i = 0; i < taskCount; i++) {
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
        doneLatch.await();
        executorService.shutdown();
    }
}
