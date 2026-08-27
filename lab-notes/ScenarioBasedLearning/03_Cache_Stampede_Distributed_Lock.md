# Update: 26.08.25

---
# 인기 상품 캐시 만료 시점의 DB 장애 (Cache Stampede)

## 1. 개요 및 문제 상황
- **시스템 구조**:
  ```
  Client → Spring Boot App → Redis (캐시, TTL 60초) → (캐시 미스 시) MySQL
  ```
  ```java
  public ProductDetail getProduct(Long productId) {
      String cached = redisTemplate.opsForValue().get("product:" + productId);
      if (cached != null) {
          return deserialize(cached);
      }
      ProductDetail product = productRepository.findById(productId).orElseThrow(); // DB 조회
      redisTemplate.opsForValue().set("product:" + productId, serialize(product), Duration.ofSeconds(60));
      return product;
  }
  ```
- **발생 문제**: 인플루언서 방송으로 특정 상품에 초당 5,000건의 조회가 몰리는 상황에서, 정확히 60초(TTL) 간격으로 DB CPU가 100%까지 튀고 응답 지연·5xx 에러가 동반됨.

## 2. 레이어별 원인 분석 및 CS 개념
- **문제 발생 레이어**: App (캐시 미스 처리 로직) + Cache 계층
- **관련 핵심 CS 원리**:
  - **Cache Stampede (Thundering Herd, Dog-piling)**: 캐시 키가 만료되는 찰나에 대기 중이던 대량의 동시 요청이 전부 `null`을 받고, **각자 독립적으로** DB를 조회 + 캐시를 갱신함. 원래는 데이터 하나만 조회해도 모든 요청에 충분한데, 그 사실을 아무도 몰라 동일 쿼리를 수천 번 중복 실행하게 됨.
  - TTL이 정확히 60초이기 때문에, 부하가 60초마다 주기적으로 스파이크 형태로 나타남 — 이 주기성 자체가 캐시 만료가 원인이라는 강력한 단서.

## 3. 해결 방안 및 Trade-off

### 방안 A: 분산 락 기반 Cache Mutex (Redisson `RLock`)
- **동작 방식**:
  ```
  1. 캐시 미스 발생
  2. Redis에 락 획득 시도 (예: SETNX "lock:product:1")
  3. 락 획득 성공 → 이 요청만 DB 조회 + 캐시 갱신 + 락 해제
  4. 락 획득 실패 → 락 해제를 기다렸다가, 락을 얻으면 DB로 바로 가지 않고
     캐시를 한 번 더 확인(double-checked locking) → 이미 채워져 있으면 그 값을 반환
  ```
  - `synchronized`/`ReentrantLock` 같은 인메모리 락은 JVM 힙 메모리 위의 락 객체를 두고 경쟁하는 것이라 인스턴스 경계를 넘지 못함. 앱 서버가 여러 대라면 부분적으로만 효과가 있음. 락 상태를 Redis 같은 **외부 공유 저장소**에 둬야 인스턴스 수와 무관하게 전역적으로 "딱 하나"만 통과시킬 수 있음.
- **장점**: DB로 가는 요청을 정확히 1개로 제한 — DB 부하 스파이크를 완전히 제거.
- **단점/한계**: 락을 얻지 못한 나머지 요청들은 결국 **응답이 지연**됨(락 해제까지 대기). 대기가 블로킹 방식이면 WAS 스레드가 대기 상태로 묶여, 대량 동시 요청 시 스레드 고갈로 이어질 수 있음(구조적으로 이전 시나리오의 "자원을 붙잡은 채 대기 → 고갈" 패턴과 동일).

## 4. 심화: Stale-While-Revalidate (락 대기 없는 캐시 갱신)

**추가 조건**: 락 대기 자체를 없애고 싶다 — 아무도 기다리지 않고, 오래된 데이터라도 즉시 응답받아야 한다.

### 4.1 왜 기존 Redis TTL 방식을 그대로 못 쓰는가
Redis의 물리적 TTL이 지나면 키 자체가 삭제되기 때문에, "오래된 값이라도 즉시 반환"이 불가능하다. 만료 여부를 Redis에 맡기지 않고 직접 관리해야 한다.

### 4.2 동작 방식: 논리적 만료 시각을 데이터와 함께 저장
- Redis 물리적 TTL은 훨씬 길게(사실상 무제한에 가깝게) 설정해 키가 삭제되지 않게 한다.
- 캐시 값 안에 실제 데이터와 함께 **논리적 만료 시각**(`logicalExpireAt`)을 같이 저장한다.
  ```java
  record CachedProduct(ProductDetail data, long logicalExpireAt) {}
  ```
- 읽기 흐름:
  ```
  1. Redis에서 값 조회 (키는 물리적으로 항상 존재)
  2. logicalExpireAt이 아직 안 지났으면 → 즉시 반환 (대부분의 요청)
  3. logicalExpireAt이 지났으면 →
     a) 그 "오래된" 데이터를 즉시 반환 (대기 없음)
     b) 동시에 아주 짧은 TTL의 가벼운 락 획득을 시도
     c) 락 획득 성공 → 이 요청(또는 백그라운드)만 DB 조회 후
        새 데이터 + 새 logicalExpireAt으로 캐시 갱신
     d) 락 획득 실패 → 대기하지 않고 그대로 오래된 데이터 반환
  ```

### 4.3 분산 락(방안 A) 방식과의 핵심 차이
락을 못 얻은 요청이 **기다리지 않는다**는 점이 결정적 차이. 분산 락 방식은 "정확하지만 느려질 수 있는" 선택이고, Stale-While-Revalidate는 "항상 빠르지만 잠깐 오래된 데이터를 보여줄 수 있는" 선택 — 정합성과 응답 속도 사이의 트레이드오프를 어느 쪽으로 기울일지의 문제.

## 5. 기술 면접 대비 요약 (Key Takeaway)
- **Q. 캐시 TTL 만료 시점에 DB 부하가 순간적으로 튀는 현상을 뭐라고 하나요? 어떻게 막나요?**
- **A.** Cache Stampede(Thundering Herd)라고 하며, 캐시가 만료되는 순간 몰려있던 대량의 동시 요청이 전부 캐시 미스를 겪고 각자 독립적으로 동일한 DB 조회를 중복 실행해서 발생한다. 해결책은 분산 락(Redis 기반 Cache Mutex)으로 "딱 한 요청만" DB를 조회하게 강제하는 것이며, 이때 락을 얻은 뒤에도 캐시를 한 번 더 확인해 중복 조회를 막아야 한다. 다만 락을 얻지 못한 나머지 요청은 응답이 지연되고, 대기 방식에 따라 WAS 스레드 고갈로 이어질 수 있다는 트레이드오프가 있다.
- **Q. 락 대기 없이 Cache Stampede를 막으려면 어떻게 하나요?**
- **A.** Stale-While-Revalidate 패턴을 쓴다. Redis의 물리적 TTL에 만료 판단을 맡기지 않고, 캐시 값 안에 논리적 만료 시각을 직접 저장·관리한다. 만료가 지나도 즉시 기존(오래된) 값을 반환하고, 동시에 짧은 TTL의 가벼운 락을 얻은 요청 하나만 백그라운드로 DB를 조회해 캐시를 갱신한다. 락을 못 얻은 요청은 기다리지 않고 그대로 오래된 데이터를 반환한다. 분산 락 방식이 정합성을 우선하는 대신 지연을 감수하는 선택이라면, 이 방식은 응답 속도를 우선하는 대신 일시적으로 오래된 데이터를 보여주는 것을 감수하는 선택이다.
---
