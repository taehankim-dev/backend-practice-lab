package com.dev.lab.lock;

public class SynchronizedCounter {

    private int count = 0;

    // count++는 read-modify-write 3단계로 이루어져 원자적이지 않다.
    // synchronized로 임계 구역을 감싸 두 스레드가 동시에 같은 값을 읽고 덮어쓰는 것을 막는다.
    public synchronized void increment() {
        count++;
    }

    public synchronized int getCount() {
        return count;
    }
}
