package com.dev.lab.scenario.cachestampede;

// logicalExpireAt은 epoch 밀리초. 물리 TTL과 별개로, 이 시각이 지나면 "오래된 값"으로 취급한다.
public record CachedProduct(ProductDetail data, long logicalExpireAt) {
}
