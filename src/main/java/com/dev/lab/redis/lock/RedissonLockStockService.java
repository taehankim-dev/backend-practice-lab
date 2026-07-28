package com.dev.lab.redis.lock;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.concurrent.TimeUnit;

/**
 * 재고 차감(읽기 -> 계산 -> 쓰기) 구간 전체를 Redisson 분산 락으로 감싼다.
 * synchronized/ReentrantLock은 같은 JVM 안에서만 상호 배제를 보장하지만,
 * RLock은 Redis를 중재자로 삼아 서로 다른 서버 인스턴스끼리도 같은 락을 공유할 수 있다.
 * tryLock(waitTime, leaseTime)의 leaseTime은, 락을 쥔 프로세스가 죽어 unlock을 못 하더라도
 * 일정 시간 뒤 자동 해제되게 하는 안전장치다.
 */
public class RedissonLockStockService {

    private static final String STOCK_KEY = "lab:stock";
    private static final String LOCK_KEY = "lab:stock:lock";
    private static final long WAIT_SECONDS = 5;
    private static final long LEASE_SECONDS = 3;

    private final StringRedisTemplate redisTemplate;
    private final RedissonClient redissonClient;

    public RedissonLockStockService(StringRedisTemplate redisTemplate, RedissonClient redissonClient) {
        this.redisTemplate = redisTemplate;
        this.redissonClient = redissonClient;
    }

    public void initStock(int quantity) {
        redisTemplate.opsForValue().set(STOCK_KEY, String.valueOf(quantity));
    }

    public int getStock() {
        return Integer.parseInt(redisTemplate.opsForValue().get(STOCK_KEY));
    }

    public void decreaseWithLock() {
        RLock lock = redissonClient.getLock(LOCK_KEY);
        boolean acquired = false;
        try {
            acquired = lock.tryLock(WAIT_SECONDS, LEASE_SECONDS, TimeUnit.SECONDS);
            if (!acquired) {
                throw new IllegalStateException("분산 락 획득 실패: " + LOCK_KEY);
            }
            int current = getStock();
            redisTemplate.opsForValue().set(STOCK_KEY, String.valueOf(current - 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
