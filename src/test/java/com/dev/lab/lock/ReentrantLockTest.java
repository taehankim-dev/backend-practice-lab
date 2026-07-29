package com.dev.lab.lock;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ReentrantLockTest {

    private static final int THREAD_COUNT = 100;
    private static final int INCREMENTS_PER_THREAD = 1_000;
    private static final int EXPECTED_COUNT = THREAD_COUNT * INCREMENTS_PER_THREAD;

    @Test
    void ReentrantLock_적용_시_카운트가_항상_정확하다() throws InterruptedException {
        ReentrantLockCounter counter = new ReentrantLockCounter();

        long elapsed = runConcurrently(THREAD_COUNT, () -> {
            for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
                counter.increment();
            }
        });

        int actual = counter.getCount();
        System.out.println("[ReentrantLockCounter] 기대값: "
                + EXPECTED_COUNT + " / 실제값: "
                + actual + " / 소요 시간: "
                + TimeUnit.NANOSECONDS.toMillis(elapsed) + "ms");

        assertThat(actual).isEqualTo(EXPECTED_COUNT);
    }

    @Test
    void 락_점유_중_짧은_타임아웃으로_접근하면_대기를_포기한다() throws InterruptedException {
        TimeoutLockResource resource = new TimeoutLockResource();
        ExecutorService executorService = Executors.newSingleThreadExecutor();
        CountDownLatch holdingLatch = new CountDownLatch(1);

        // 한 스레드가 500ms 동안 자원을 점유한다.
        executorService.submit(() -> {
            try {
                resource.access(500, 1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                holdingLatch.countDown();
            }
        });

        Thread.sleep(100); // 위 스레드가 확실히 락을 잡을 시간을 확보

        long start = System.currentTimeMillis();
        boolean acquired = resource.access(0, 100); // 100ms만 기다리다 포기
        long elapsed = System.currentTimeMillis() - start;

        System.out.println("[TimeoutLockResource] 락 획득 여부: " + acquired + " / 대기 시간: " + elapsed + "ms");

        assertThat(acquired).isFalse();

        holdingLatch.await();
        executorService.shutdown();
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
