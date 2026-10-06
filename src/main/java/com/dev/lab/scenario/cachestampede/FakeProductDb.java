package com.dev.lab.scenario.cachestampede;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// 실제 MySQL을 대신하는 가짜 DB. 호출 횟수만 센다.
// expectedConcurrentLoaders명이 전부 들어올 때까지 응답을 미뤄서, 여러 스레드가 같은 캐시 미스
// 구간에 겹쳐 들어오는 상황을 Thread.sleep 없이 만든다. 기다려도 아무도 안 오면 2초 뒤 그냥 진행한다.
public class FakeProductDb {

    private final int expectedConcurrentLoaders;
    private final AtomicInteger loadCount = new AtomicInteger();
    private volatile CountDownLatch arrived;
    private volatile boolean failNextLoad;

    public FakeProductDb(int expectedConcurrentLoaders) {
        this.expectedConcurrentLoaders = expectedConcurrentLoaders;
        this.arrived = new CountDownLatch(expectedConcurrentLoaders);
    }

    public ProductDetail load(Long productId) {
        loadCount.incrementAndGet();
        arrived.countDown();
        try {
            arrived.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (failNextLoad) {
            failNextLoad = false;
            throw new IllegalStateException("DB 조회 실패 (테스트 주입)");
        }
        return new ProductDetail(productId, "fresh");
    }

    // 다음 load() 한 번만 실패하게 만든다.
    public void failNextLoad() {
        failNextLoad = true;
    }

    public int getLoadCount() {
        return loadCount.get();
    }
}
