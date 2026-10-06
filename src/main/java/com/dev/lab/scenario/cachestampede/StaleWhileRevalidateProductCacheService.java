package com.dev.lab.scenario.cachestampede;

import java.util.concurrent.TimeUnit;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.dev.lab.scenario.cachestampede.ProductCacheKeys.PHYSICAL_TTL_LONG;

import java.util.concurrent.ExecutorService;

/**
 * lab-notes 03번 문서 4장 — Stale-While-Revalidate.
 * 물리 TTL에 만료를 맡기지 않고, 값 안의 logicalExpireAt으로 "오래됐는지"를 직접 판단한다.
 * 오래된 값이면 기다리지 않고 즉시 반환하고, 갱신은 락을 얻은 요청 하나만 백그라운드에서 한다.
 *
 * (작업 순서 3/6 — package-info.java 참고) TODO:
 * 1) 캐시를 읽는다. 값이 없으면(콜드 스타트) fakeProductDb.load(...)로 DB에서 읽고,
 * 새 CachedProduct(data, 지금부터 60초 뒤)를 PHYSICAL_TTL_LONG으로 저장한 뒤 data를 반환한다.
 * 2) 값이 있으면 decode 후 logicalExpireAt이 지나지 않았는지 확인한다. 지나지 않았으면 data를 그대로 반환한다.
 * 3) logicalExpireAt이 지났으면(오래된 값), 아래 순서로 처리한다. 이 전체가 한 번의 호출 안에서 끝난다.
 * a) refreshExecutor.submit(...)으로 갱신 작업을 제출한다. 갱신 작업의 내용은 다음 4)에 적는다.
 * b) 제출 직후 캐시에 들어있던 오래된 data를 반환한다. 갱신이 끝날 때까지 기다리지 않는다.
 * 4) 갱신 작업(executor 스레드에서 실행)은 다음 순서다.
 * a) redissonClient.getLock(ProductCacheKeys.refreshLockKey(productId))로 락 객체를
 * 얻는다.
 * b) lock.tryLock(0, 락 유지 시간, TimeUnit.SECONDS)로 대기 없이 락을 시도한다.
 * 실패하면 아무것도 하지 않고 끝낸다 — 다른 누군가가 이미 갱신 중이다.
 * c) 성공하면 fakeProductDb.load(...)로 새 데이터를 읽고, 새 CachedProduct(data, 지금부터 60초
 * 뒤)를
 * PHYSICAL_TTL_LONG으로 캐시에 다시 저장한다.
 * d) finally에서 lock.isHeldByCurrentThread()를 확인한 뒤 unlock한다.
 * 주의: tryLock과 unlock은 반드시 같은 스레드(executor 스레드)에서 호출해야 한다. Redisson 락은 획득한
 * 스레드만 해제할 수 있으므로, 요청 스레드에서 tryLock을 하고 executor에서 unlock하면 안 된다.
 *
 * (작업 순서 4/6 — package-info.java 참고) 남은 작업 A: 콜드 스타트 중복 조회 방지
 * 힌트 1) 캐시가 비어 있으면 DB로 바로 가지 말고, refreshLockKey 락을 얻는 것부터 시작한다.
 * 힌트 2) 락을 얻은 뒤 캐시를 한 번 더 읽고, 그 사이 누가 채워 두었으면 DB를 건너뛴다.
 * 힌트 3) 락 대기 시간과 유지 시간은 상수로 선언한다. 방안 A와 같은 5초/10초가 기준이다.
 * FakeProductDb가 2초 동안 응답을 미루므로, 대기 시간은 그보다 길어야 한다.
 * 힌트 4) 락을 얻지 못했을 때 어떻게 할지 직접 정한다. 예외를 던질지, 다른 방법을 쓸지 결정하고,
 * 그 선택의 트레이드오프를 주석으로 남긴다. 반환할 오래된 값이 없다는 점을 고려한다.
 * 힌트 5) finally에서 isHeldByCurrentThread를 확인한 뒤 unlock한다.
 *
 * (작업 순서 5/6 — package-info.java 참고) 남은 작업 B: 갱신 실패 처리
 * 힌트 1) 갱신 작업 안의 DB 조회가 실패하면 예외가 Future 안에 조용히 묻힌다. 실패를 ERROR 로그로 남긴다.
 * 로거는 LoggerFactory.getLogger(StaleWhileRevalidateProductCacheService.class)로
 * 만든다.
 * 힌트 2) 실패해도 캐시 값은 건드리지 않아서 오래된 값이 그대로 남아야 한다.
 * 힌트 3) 실패하더라도 락은 반드시 풀려야 한다. 예외가 어디서 던져지든 finally가 실행되는지 확인한다.
 */
public class StaleWhileRevalidateProductCacheService {

    private final Logger log = LoggerFactory.getLogger(StaleWhileRevalidateProductCacheService.class);

    private final StringRedisTemplate redisTemplate;
    private final RedissonClient redissonClient;
    private final FakeProductDb fakeProductDb;
    private final ExecutorService refreshExecutor;

    private static final long WAIT_SECONDS = 5;
    private static final long LEASE_SECONDS = 10;

    public StaleWhileRevalidateProductCacheService(StringRedisTemplate redisTemplate, RedissonClient redissonClient,
            FakeProductDb fakeProductDb, ExecutorService refreshExecutor) {
        this.redisTemplate = redisTemplate;
        this.redissonClient = redissonClient;
        this.fakeProductDb = fakeProductDb;
        this.refreshExecutor = refreshExecutor;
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

                String reCacheValue = redisTemplate.opsForValue().get(ProductCacheKeys.cacheKey(productId));
                if (reCacheValue != null) {
                    return ProductCacheKeys.decode(reCacheValue).data();
                } else {
                    ProductDetail productDetail = fakeProductDb.load(productId);
                    redisTemplate.opsForValue().set(ProductCacheKeys.cacheKey(productId),
                            ProductCacheKeys.encode(
                                    new CachedProduct(productDetail, System.currentTimeMillis() + 60 * 1000)),
                            PHYSICAL_TTL_LONG);
                    return productDetail;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("캐시 갱신 락 대기 중 인터럽트: " + ProductCacheKeys.refreshLockKey(productId), e);
            } finally {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }

        } else {
            CachedProduct cachedProduct = ProductCacheKeys.decode(cacheValue);
            long now = System.currentTimeMillis();
            if (now < cachedProduct.logicalExpireAt()) {
                return cachedProduct.data();
            } else {
                refreshExecutor.submit(() -> {
                    RLock lock = redissonClient.getLock(ProductCacheKeys.refreshLockKey(productId));
                    try {
                        boolean isAcquired = lock.tryLock(0, LEASE_SECONDS, TimeUnit.SECONDS);
                        if (!isAcquired) {
                            return;
                        }
                        String current = redisTemplate.opsForValue().get(ProductCacheKeys.cacheKey(productId));
                        if (current != null
                                && ProductCacheKeys.decode(current).logicalExpireAt() > System.currentTimeMillis()) {
                            return;
                        }

                        try {
                            ProductDetail newProductDetail = fakeProductDb.load(productId);
                            redisTemplate.opsForValue().set(ProductCacheKeys.cacheKey(productId),
                                    ProductCacheKeys.encode(new CachedProduct(newProductDetail,
                                            System.currentTimeMillis() + 60 * 1000)),
                                    PHYSICAL_TTL_LONG);
                        } catch (Exception e) {
                            log.error("Failed to refresh cache for product {}", productId, e);
                        }

                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        log.warn("캐시 갱신 중 인터럽트되어 갱신을 건너뜀: product {}", productId, e);
                    } finally {
                        if (lock.isHeldByCurrentThread()) {
                            lock.unlock();
                        }
                    }
                });
                return cachedProduct.data();
            }

        }
    }
}
