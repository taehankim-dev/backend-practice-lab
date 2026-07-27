package com.dev.lab.concurrent;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrentMapTest {

    private static final String KEY = "hits";
    private static final int THREAD_COUNT = 100;
    private static final int INCREMENTS_PER_THREAD = 1_000;
    private static final int EXPECTED_COUNT = THREAD_COUNT * INCREMENTS_PER_THREAD;

    @Test
    void HashMap은_get_후_put이_원자적이지_않아_카운트가_유실된다() throws InterruptedException {
        UnsafeWordCounter counter = new UnsafeWordCounter();
        counter.put(KEY);

        runConcurrently(THREAD_COUNT, () -> {
            for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
                counter.increment(KEY);
            }
        });

        int actual = counter.get(KEY);
        System.out.println("[UnsafeWordCounter] 기대값: " + EXPECTED_COUNT + " / 실제값: " + actual
                + " / 유실된 카운트: " + (EXPECTED_COUNT - actual));

        assertThat(actual).isLessThan(EXPECTED_COUNT);
    }

    @Test
    void ConcurrentHashMap은_merge로_카운트가_항상_정확하다() throws InterruptedException {
        SafeWordCounter counter = new SafeWordCounter();
        counter.put(KEY);

        runConcurrently(THREAD_COUNT, () -> {
            for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
                counter.increment(KEY);
            }
        });

        int actual = counter.get(KEY);
        System.out.println("[SafeWordCounter] 기대값: " + EXPECTED_COUNT + " / 실제값: " + actual);

        assertThat(actual).isEqualTo(EXPECTED_COUNT);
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
        doneLatch.await();
        executorService.shutdown();
    }
}
