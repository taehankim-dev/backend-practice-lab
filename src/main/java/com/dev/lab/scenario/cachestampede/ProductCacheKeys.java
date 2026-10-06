package com.dev.lab.scenario.cachestampede;

import java.time.Duration;

// 키 규칙과 직렬화 형식. 시나리오의 초점이 아니라 보일러플레이트라 미리 제공한다.
public final class ProductCacheKeys {

    // 미적용/분산 락 버전: 문서의 TTL 60초
    public static final Duration PHYSICAL_TTL_SHORT = Duration.ofSeconds(60);
    // SWR 버전: 논리 만료 전까지 키가 물리적으로 사라지지 않도록 길게 잡는다
    public static final Duration PHYSICAL_TTL_LONG = Duration.ofHours(1);

    private ProductCacheKeys() {
    }

    public static String cacheKey(Long productId) {
        return "lab:product:" + productId;
    }

    public static String refreshLockKey(Long productId) {
        return "lab:product:lock:" + productId;
    }

    public static String encode(CachedProduct cached) {
        return cached.logicalExpireAt() + "|" + cached.data().id() + "|" + cached.data().name();
    }

    public static CachedProduct decode(String raw) {
        String[] parts = raw.split("\\|", 3);
        ProductDetail data = new ProductDetail(Long.parseLong(parts[1]), parts[2]);
        return new CachedProduct(data, Long.parseLong(parts[0]));
    }
}
