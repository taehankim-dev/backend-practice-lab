package com.dev.lab.concurrent;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class AtomicCounterTest {

    private static final int THREAD_COUNT = 100;
    private static final int INCREMENTS_PER_THREAD = 1_000;
    private static final int EXPECTED_COUNT = THREAD_COUNT * INCREMENTS_PER_THREAD;

    @Test
    void primitive_int는_락_없이_증가시키면_카운트가_유실된다() throws InterruptedException {
        PlainIntCounter counter = new PlainIntCounter();

        long elapsedNanos = runConcurrently(THREAD_COUNT, () -> {
            for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
                counter.increment();
            }
        });

        int actual = counter.get();
        System.out.println("[PlainIntCounter] 기대값: " + EXPECTED_COUNT + " / 실제값: " + actual
                + " / 유실된 카운트: " + (EXPECTED_COUNT - actual)
                + " / 소요시간: " + toMillis(elapsedNanos) + "ms");

        assertThat(actual).isLessThan(EXPECTED_COUNT);
    }

    @Test
    void AtomicInteger는_CAS_연산으로_카운트가_항상_정확하다() throws InterruptedException {
        AtomicIntCounter counter = new AtomicIntCounter();

        long elapsedNanos = runConcurrently(THREAD_COUNT, () -> {
            for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
                counter.increment();
            }
        });

        int actual = counter.get();
        System.out.println("[AtomicIntCounter] 기대값: " + EXPECTED_COUNT + " / 실제값: " + actual
                + " / 소요시간: " + toMillis(elapsedNanos) + "ms");

        assertThat(actual).isEqualTo(EXPECTED_COUNT);
    }

    @Test
    void LongAdder는_분산_누적으로_카운트가_항상_정확하다() throws InterruptedException {
        LongAdderCounter counter = new LongAdderCounter();

        long elapsedNanos = runConcurrently(THREAD_COUNT, () -> {
            for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
                counter.increment();
            }
        });

        long actual = counter.get();
        System.out.println("[LongAdderCounter] 기대값: " + EXPECTED_COUNT + " / 실제값: " + actual
                + " / 소요시간: " + toMillis(elapsedNanos) + "ms");

        assertThat(actual).isEqualTo(EXPECTED_COUNT);
    }

    private long toMillis(long nanos) {
        return TimeUnit.NANOSECONDS.toMillis(nanos);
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
