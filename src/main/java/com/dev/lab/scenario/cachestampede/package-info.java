/**
 * lab-notes/ScenarioBasedLearning/03_Cache_Stampede_Distributed_Lock.md 재현.
 * 캐시 키가 만료되는 순간 동시 요청이 전부 미스를 겪고 DB로 몰리는 Cache Stampede를 재현하고,
 * 분산 락(Redisson RLock) 기반 Cache Mutex로 DB 조회를 1회로 줄이는 방안 A와,
 * 락 대기 없이 오래된 값을 즉시 돌려주는 Stale-While-Revalidate(논리적 만료 시각 저장)를 코드로 증명한다.
 *
 * 공용 보일러플레이트(ProductDetail, CachedProduct, ProductCacheKeys, FakeProductDb)는 미리 제공되어 있다.
 * 직렬화 형식과 키 규칙은 이 시나리오의 초점이 아니므로 건드리지 않는다.
 *
 * 작업 순서 (이 순서대로 진행하세요):
 *   1. NoLockProductCacheService.getProduct() — 문제를 재현하는 미적용 버전부터 작성한다.
 *   2. DistributedLockProductCacheService.getProduct() — 분산 락 + double-checked 캐시 조회 (방안 A).
 *   3. StaleWhileRevalidateProductCacheService.getProduct() — 논리 만료 시각 기반 즉시 반환 + 백그라운드 갱신 (심화).
 *   4. StaleWhileRevalidateProductCacheService.getProduct() 콜드 스타트 분기 — 락과 재확인을 추가해 동시 요청의
 *      DB 조회를 1회로 줄인다 (SWR 남은 작업 A, 힌트는 해당 클래스 Javadoc 참고).
 *   5. StaleWhileRevalidateProductCacheService 갱신 작업 — DB 조회 실패를 ERROR 로그로 남기고, 캐시와 락은 보존한다
 *      (SWR 남은 작업 B, 힌트는 해당 클래스 Javadoc 참고).
 *   6. ./gradlew test --tests "com.dev.lab.scenario.cachestampede.*" 로 모든 테스트가 GREEN인지 확인한다.
 *      (Docker Desktop이 실행 중이어야 Testcontainers가 Redis를 띄운다)
 */
package com.dev.lab.scenario.cachestampede;
