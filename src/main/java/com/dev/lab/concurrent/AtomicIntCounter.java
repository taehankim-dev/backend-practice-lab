package com.dev.lab.concurrent;

import java.util.concurrent.atomic.AtomicInteger;

/*
 * CAS(Compare-And-Swap) 기반으로,
 * 스레드를 블로킹하는 락 없이도 원자적 증가를 보장한다.
 * 성능 튜닝 시, synchronized로 인한 컨텍스트 스위칭 비용을 줄일 수 있지만,
 * 경쟁이 심할 때는 오히려 느려질 수 있다.
 * 락 기반 동시성제어 방식과 성능을 비교하기 위한 구현으로 사용된다.
 */
public class AtomicIntCounter {

    private final AtomicInteger count = new AtomicInteger(0);

    public void increment() {
        count.incrementAndGet();
    }

    public int get() {
        return count.get();
    }
}
