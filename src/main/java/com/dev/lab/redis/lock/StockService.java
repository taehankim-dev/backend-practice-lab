package com.dev.lab.redis.lock;

import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 재고 값을 이 JVM이 아니라 Redis에 둔다 — 여러 서버 인스턴스가 공유하는 자원을 흉내내기 위함이다.
 * decreaseWithoutLock()은 get과 set 사이를 아무도 막지 않아서,
 * 여러 스레드(=여러 서버라고 가정)가 같은 값을 읽고 각자 -1 해서 덮어쓰면 차감이 유실된다.
 */
public class StockService {

    private static final String STOCK_KEY = "lab:stock";

    private final StringRedisTemplate redisTemplate;

    public StockService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void initStock(int quantity) {
        redisTemplate.opsForValue().set(STOCK_KEY, String.valueOf(quantity));
    }

    public int getStock() {
        return Integer.parseInt(redisTemplate.opsForValue().get(STOCK_KEY));
    }

    public void decreaseWithoutLock() {
        int current = getStock();
        redisTemplate.opsForValue().set(STOCK_KEY, String.valueOf(current - 1));
    }
}
