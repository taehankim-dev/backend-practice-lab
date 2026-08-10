package com.dev.lab.db;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @DataJpaTest는 기본적으로 테스트 메서드 전체를 하나의 트랜잭션으로 감싸고 끝나면 롤백한다.
 * 이 상태로 두면 워커 스레드들이 각자 여는 트랜잭션에서 setUp 단계에 저장한 초기 데이터를 (커밋되지 않았으니) 못 보게 되므로,
 * NOT_SUPPORTED로 이 동작을 꺼서 각 리포지토리 호출이 즉시 커밋되게 한다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("postgres")
@Import({NoLockStockService.class, PessimisticLockStockService.class,
        OptimisticLockStockService.class, OptimisticLockStockFacade.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class StockConcurrencyTest {

    private static final int THREAD_COUNT = 100;
    private static final long INITIAL_STOCK = 100L;
    private static final long DECREASE_AMOUNT = 1L;

    @Autowired
    private ProductStockRepository productStockRepository;
    @Autowired
    private OptimisticProductStockRepository optimisticProductStockRepository;
    @Autowired
    private NoLockStockService noLockStockService;
    @Autowired
    private PessimisticLockStockService pessimisticLockStockService;
    @Autowired
    private OptimisticLockStockFacade optimisticLockStockFacade;

    @AfterEach
    void tearDown() {
        productStockRepository.deleteAll();
        optimisticProductStockRepository.deleteAll();
    }

    @Test
    void 락_미적용_시_동시_차감으로_재고가_정확히_0이_되지_않는다() throws InterruptedException {
        Long id = productStockRepository.save(new ProductStock(INITIAL_STOCK)).getId();

        long elapsed = runConcurrently(THREAD_COUNT, () -> noLockStockService.decrease(id, DECREASE_AMOUNT));

        long actual = productStockRepository.findById(id).orElseThrow().getQuantity();
        System.out.println("[NoLockStockService] 기대 재고: 0 / 실제 재고: " + actual
                + " / 소요 시간: " + TimeUnit.NANOSECONDS.toMillis(elapsed) + "ms");

        // get-then-set 사이에 다른 트랜잭션이 끼어들어 일부 차감이 유실된다.
        assertThat(actual).isNotEqualTo(0);
    }

    @Test
    void 비관적_락_적용_시_재고가_정확히_0으로_차감된다() throws InterruptedException {
        Long id = productStockRepository.save(new ProductStock(INITIAL_STOCK)).getId();

        long elapsed = runConcurrently(THREAD_COUNT, () -> pessimisticLockStockService.decrease(id, DECREASE_AMOUNT));

        long actual = productStockRepository.findById(id).orElseThrow().getQuantity();
        System.out.println("[PessimisticLockStockService] 기대 재고: 0 / 실제 재고: " + actual
                + " / 소요 시간: " + TimeUnit.NANOSECONDS.toMillis(elapsed) + "ms");

        assertThat(actual).isEqualTo(0);
    }

    @Test
    void 낙관적_락과_재시도_적용_시_재고가_정확히_0으로_차감된다() throws InterruptedException {
        Long id = optimisticProductStockRepository.save(new OptimisticProductStock(INITIAL_STOCK)).getId();

        long elapsed = runConcurrently(THREAD_COUNT,
                () -> optimisticLockStockFacade.decreaseWithRetry(id, DECREASE_AMOUNT));

        OptimisticProductStock result = optimisticProductStockRepository.findById(id).orElseThrow();
        System.out.println("[OptimisticLockStockFacade] 기대 재고: 0 / 실제 재고: " + result.getQuantity()
                + " / 최종 버전: " + result.getVersion()
                + " / 소요 시간: " + TimeUnit.NANOSECONDS.toMillis(elapsed) + "ms");

        assertThat(result.getQuantity()).isEqualTo(0);
    }

    private long runConcurrently(int threadCount, Runnable task) throws InterruptedException {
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
        long start = System.nanoTime();
        startLatch.countDown();
        doneLatch.await();
        long elapsed = System.nanoTime() - start;

        executorService.shutdown();
        return elapsed;
    }
}
