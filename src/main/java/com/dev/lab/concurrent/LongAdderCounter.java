package com.dev.lab.concurrent;

import java.util.concurrent.atomic.LongAdder;

/*
 * 스레드별로 값을 분산 누적했다가 합산하는 방식이라, 
 * 경쟁이 심할 때 AtomicInteger보다 CAS 충돌이 적다.
 * 락 기반 동시성제어 방식과 성능을 비교하기 위한 구현으로 사용된다.
 */
public class LongAdderCounter {

    private final LongAdder count = new LongAdder();

    public void increment() {
        count.increment();
    }

    public long get() {
        return count.sum();
    }
}
