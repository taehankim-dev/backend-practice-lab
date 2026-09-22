package com.dev.lab.scenario.lostupdate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @DataJpaTest는 기본적으로 메서드 전체를 하나의 트랜잭션으로 감싸고 끝나면 롤백한다.
 *               이 상태로 두면 워커 스레드들이 각자 여는 트랜잭션이 서로의 커밋을 보지 못하므로,
 *               NOT_SUPPORTED로 이 동작을 꺼서 각 스레드의 issue() 호출이 즉시 커밋되게 한다.
 *               (com.dev.lab.db.StockConcurrencyTest와 동일한 패턴)
 *
 *               application.yaml(기본 프로필)의 dialect가 MySQLDialect라 DDL에
 *               "engine=InnoDB"가 붙는데,
 * @DataJpaTest가 자동 대체하는 H2는 이 구문을 모른다. application-test.yaml의 H2Dialect를
 *               쓰도록 test 프로필을 명시해야 스키마 생성이 깨지지 않는다.
 */
@DataJpaTest
@ActiveProfiles("test")
@Import({ NoLockCouponService.class, AtomicUpdateCouponService.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LostUpdateScenarioTest {

    private static final int COUPON_STOCK = 100;
    private static final int REQUEST_COUNT = 300; // 재고보다 훨씬 많은 요청을 동시에 몰아 경쟁 조건을 강제로 만든다.

    @Autowired
    private CouponStockRepository couponStockRepository;
    @Autowired
    private NoLockCouponService noLockCouponService;
    @Autowired
    private AtomicUpdateCouponService atomicUpdateCouponService;

    @AfterEach
    void tearDown() {
        couponStockRepository.deleteAll();
    }

    @Test
    void 락_없이_체크_후_차감하면_재고보다_많은_쿠폰이_발급된다() throws InterruptedException {
        Long stockId = couponStockRepository.save(new CouponStock(COUPON_STOCK)).getId();
        AtomicInteger issuedCount = new AtomicInteger();

        runConcurrently(REQUEST_COUNT, () -> {
            if (noLockCouponService.issue(stockId)) {
                issuedCount.incrementAndGet();
            }
        });

        System.out.println("[NoLockCouponService] 재고: " + COUPON_STOCK
                + " / 발급된 쿠폰 수: " + issuedCount.get());

        // 두 스레드가 같은 remaining을 동시에 읽고 둘 다 "발급 가능"으로 판단할 수 있어, 재고보다 많이 발급된다.
        assertThat(issuedCount.get()).isGreaterThan(COUPON_STOCK);
    }

    @Test
    void 원자적_조건부_UPDATE_적용_시_정확히_재고만큼만_발급된다() throws InterruptedException {
        Long stockId = couponStockRepository.save(new CouponStock(COUPON_STOCK)).getId();
        AtomicInteger issuedCount = new AtomicInteger();

        runConcurrently(REQUEST_COUNT, () -> {
            if (atomicUpdateCouponService.issue(stockId)) {
                issuedCount.incrementAndGet();
            }
        });

        int remaining = couponStockRepository.findById(stockId).orElseThrow().getRemaining();
        System.out.println("[AtomicUpdateCouponService] 발급된 쿠폰 수: " +
                issuedCount.get()
                + " / 남은 재고: " + remaining);

        assertThat(issuedCount.get()).isEqualTo(COUPON_STOCK);
        assertThat(remaining).isZero();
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
