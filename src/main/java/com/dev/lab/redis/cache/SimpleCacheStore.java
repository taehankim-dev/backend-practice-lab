package com.dev.lab.redis.cache;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

// StringRedisTemplate으로 TTL이 있는 캐시를 흉내낸다. TTL이 지나면 Redis가 알아서 키를 지워줘서, 애플리케이션이 만료를 직접 관리할 필요가 없다.
public class SimpleCacheStore {

    private final StringRedisTemplate redisTemplate;

    public SimpleCacheStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void put(String key, String value, Duration ttl) {
        redisTemplate.opsForValue().set(key, value, ttl);
    }

    public String get(String key) {
        return redisTemplate.opsForValue().get(key);
    }

    public Long getExpireSeconds(String key) {
        return redisTemplate.getExpire(key);
    }
}
