package com.dev.lab.scenario.cachestampede;

import static com.dev.lab.scenario.cachestampede.ProductCacheKeys.PHYSICAL_TTL_SHORT;

import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * lab-notes 03번 문서 1장의 getProduct()를 그대로 재현하는 미적용 버전.
 * 캐시가 비어있는 순간 동시에 들어온 요청들이 전부 미스를 겪고, 락 없이 각자 DB로 가서
 * 같은 쿼리를 중복 실행한다(Cache Stampede).
 *
 * (작업 순서 1/6 — package-info.java 참고) TODO:
 * 1) redisTemplate.opsForValue().get(ProductCacheKeys.cacheKey(productId))로 캐시를
 * 읽는다.
 * 2) 값이 있으면 ProductCacheKeys.decode(...)로 풀어서 data를 반환한다.
 * 3) 없으면(미스) fakeProductDb.load(productId)로 DB에서 읽는다.
 * 4) new CachedProduct(data, 지금부터 60초 뒤 epoch 밀리초)를
 * ProductCacheKeys.encode(...)로 직렬화해
 * PHYSICAL_TTL_SHORT TTL로 저장한다.
 * 5) data를 반환한다.
 * 주의: 락을 전혀 걸지 않는다 — 여러 스레드가 미스 구간에서 DB로 동시에 가는 게 재현 목적이다.
 */
public class NoLockProductCacheService {

    private final StringRedisTemplate redisTemplate;
    private final FakeProductDb fakeProductDb;

    public NoLockProductCacheService(StringRedisTemplate redisTemplate, FakeProductDb fakeProductDb) {
        this.redisTemplate = redisTemplate;
        this.fakeProductDb = fakeProductDb;
    }

    public ProductDetail getProduct(Long productId) {
        String cacheValue = redisTemplate.opsForValue().get(ProductCacheKeys.cacheKey(productId));
        if (cacheValue == null) {
            ProductDetail product = fakeProductDb.load(productId);
            CachedProduct cachedProduct = new CachedProduct(product, System.currentTimeMillis() + 60 * 1000);
            redisTemplate.opsForValue().set(ProductCacheKeys.cacheKey(productId),
                    ProductCacheKeys.encode(cachedProduct), PHYSICAL_TTL_SHORT);
            return product;
        } else {
            CachedProduct cachedProduct = ProductCacheKeys.decode(cacheValue);
            return cachedProduct.data();
        }
    }
}
