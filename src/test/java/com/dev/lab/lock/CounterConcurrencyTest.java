package com.dev.lab.lock;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class CounterConcurrencyTest {

    private static final int THREAD_COUNT = 100;
    private static final int INCREMENTS_PER_THREAD = 1_000;
    private static final int EXPECTED_COUNT = THREAD_COUNT * INCREMENTS_PER_THREAD;

    @Test
    void 락_미적용_시_Race_Condition으로_카운트가_유실된다() throws InterruptedException {
        UnsafeCounter counter = new UnsafeCounter();

        long elapsed = runConcurrently(THREAD_COUNT, () -> {
            for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
                counter.increment();
            }
        });

        int actualCount = counter.getCount();
        System.out.println("[UnsafeCounter] 기대값: " + EXPECTED_COUNT
                + " / 실제값: " + actualCount
                + " / 유실된 카운트: " + (EXPECTED_COUNT - actualCount)
                + " / 소요 시간: " + TimeUnit.NANOSECONDS.toMillis(elapsed) + "ms");

        // count++가 원자적이지 않아 유실이 발생 -> 기대값보다 작게 나온다.
        assertThat(actualCount).isLessThan(EXPECTED_COUNT);
    }

    @Test
    void synchronized_적용_시_카운트가_항상_정확하다() throws InterruptedException {
        SynchronizedCounter counter = new SynchronizedCounter();

        long elapsed = runConcurrently(THREAD_COUNT, () -> {
            for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
                counter.increment();
            }
        });

        int actualCount = counter.getCount();
        System.out.println("[SynchronizedCounter] 기대값: " + EXPECTED_COUNT
                + " / 실제값: " + actualCount
                + " / 소요 시간: " + TimeUnit.NANOSECONDS.toMillis(elapsed) + "ms");

        assertThat(actualCount).isEqualTo(EXPECTED_COUNT);
    }

    // 모든 스레드가 준비될 때까지 대기했다가 동시에 시작시켜 경쟁 상태를 최대한 확실히 재현한다.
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
