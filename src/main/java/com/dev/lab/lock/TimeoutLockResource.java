package com.dev.lab.lock;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 한 번에 하나의 스레드만 처리 가능한 자원을 흉내낸다.
 * synchronized/lock()은 락이 풀릴 때까지 무한정 대기하지만,
 * tryLock(timeout)을 쓰면 정해진 시간 동안만 기다리다 포기하고 다른 처리(재시도, 실패 응답 등)로 넘어갈 수 있다.
 */
public class TimeoutLockResource {

    private final Lock lock = new ReentrantLock();

    public boolean access(long holdMillis, long timeoutMillis) throws InterruptedException {
        if (!lock.tryLock(timeoutMillis, TimeUnit.MILLISECONDS)) {
            return false;
        }
        try {
            Thread.sleep(holdMillis);
            return true;
        } finally {
            lock.unlock();
        }
    }
}
