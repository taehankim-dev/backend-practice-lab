package com.dev.lab.scenario.cachestampede;

import static com.dev.lab.scenario.cachestampede.ProductCacheKeys.PHYSICAL_TTL_SHORT;

import java.util.concurrent.TimeUnit;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * lab-notes 03번 문서 3장 방안 A — 분산 락 기반 Cache Mutex.
 * 캐시 미스가 나도 락을 얻은 한 요청만 DB로 가고, 나머지는 락을 기다린 뒤 캐시를 한 번 더 확인해서
 * 이미 채워져 있으면 DB 없이 그 값을 쓴다(double-checked).
 *
 * (작업 순서 2/6 — package-info.java 참고) TODO:
 * 1) 캐시를 읽어 있으면 바로 반환한다 (락 없이 빠른 경로).
 * 2) 없으면 redissonClient.getLock(ProductCacheKeys.refreshLockKey(productId))로 락을
 * 얻는다.
 * tryLock(waitTime, leaseTime)을 쓰고, leaseTime은 DB 조회 최악 시간보다 길게 잡는다.
 * (락을 쥔 프로세스가 죽어도 자동 해제되게 하는 안전장치)
 * 3) 락을 얻었으면, 락을 기다리는 동안 다른 요청이 이미 캐시를 채웠을 수 있으니 캐시를 한 번 더 읽는다.
 * 있으면 그 값을 반환하고 DB는 건드리지 않는다.
 * 4) 그래도 없으면 fakeProductDb.load(...)로 DB에서 읽고, 캐시에 저장(PHYSICAL_TTL_SHORT)한 뒤
 * 반환한다.
 * 5) finally에서 락을 얻은 경우에만(isHeldByCurrentThread 확인) 해제한다.
 * 락 획득 자체가 실패한 경우 unlock을 부르면 안 된다.
 */
public class DistributedLockProductCacheService {

    private static final long WAIT_SECONDS = 5;
    private static final long LEASE_SECONDS = 10;

    private final StringRedisTemplate redisTemplate;
    private final RedissonClient redissonClient;
    private final FakeProductDb fakeProductDb;

    public DistributedLockProductCacheService(StringRedisTemplate redisTemplate, RedissonClient redissonClient,
            FakeProductDb fakeProductDb) {
        this.redisTemplate = redisTemplate;
        this.redissonClient = redissonClient;
        this.fakeProductDb = fakeProductDb;
    }

    public ProductDetail getProduct(Long productId) {
        String cacheValue = redisTemplate.opsForValue().get(ProductCacheKeys.cacheKey(productId));
        if (cacheValue == null) {
            RLock lock = redissonClient.getLock(ProductCacheKeys.refreshLockKey(productId));
            try {
                boolean isAcquired = lock.tryLock(WAIT_SECONDS, LEASE_SECONDS, TimeUnit.SECONDS);
                if (!isAcquired) {
                    throw new IllegalStateException("캐시 갱신 락 획득 실패: " + ProductCacheKeys.refreshLockKey(productId));
                }
                String cachedProduct = redisTemplate.opsForValue().get(ProductCacheKeys.cacheKey(productId));
                if (cachedProduct != null) {
                    return ProductCacheKeys.decode(cachedProduct).data();
                }
                ProductDetail productDetail = fakeProductDb.load(productId);
                redisTemplate.opsForValue().set(ProductCacheKeys.cacheKey(productId),
                        ProductCacheKeys
                                .encode(new CachedProduct(productDetail, System.currentTimeMillis() + 60 * 1000)),
                        PHYSICAL_TTL_SHORT);
                return productDetail;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            } finally {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }
        } else {
            ProductDetail productDetail = ProductCacheKeys.decode(cacheValue).data();
            return productDetail;
        }
    }
}
