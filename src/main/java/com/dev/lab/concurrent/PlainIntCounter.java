package com.dev.lab.concurrent;

/*
 * 락도, 원자적 연산도 쓰지 않는 기준선(baseline).
 * count++가 원자적이지 않음을 보여주기 위한 비교 대상.
 * 락 기반 동시성제어 방식과 성능을 비교하기 위한 구현으로 사용된다.
 */
public class PlainIntCounter {

    private int count = 0;

    public void increment() {
        count++;
    }

    public int get() {
        return count;
    }
}
