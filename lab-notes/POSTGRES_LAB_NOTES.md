# PostgreSQL & JPA 동시성 제어 실습 노트 (POSTGRES_LAB_NOTES)

이 문서는 `backend-practice-lab`의 `com.dev.lab.db` 패키지에서 실제 PostgreSQL과 JPA로 구현하고 검증한 DB 레벨 동시성 제어를 정리한 것이다. [CONCURRENCY_LAB_NOTES.md](./CONCURRENCY_LAB_NOTES.md)가 "한 JVM 안"의 락을, [REDIS_LAB_NOTES.md](./REDIS_LAB_NOTES.md)가 "여러 서버가 Redis를 중재자로 쓰는" 분산 락을 다뤘다면, 이 문서는 **정합성의 최종 보루인 데이터베이스 자신**이 락을 어떻게 다루는지를 다룬다. Problem → Solution → 면접 답변 순서는 앞선 두 문서와 동일하다.

---

## 1. DB 레벨 동시성 제어의 필요성 및 PostgreSQL 특징

### Problem — JVM 락도, Redis 분산 락도 "데이터가 있는 곳"과 분리되어 있다

지금까지 다룬 두 가지 락은 둘 다 **락과 데이터가 서로 다른 곳에 있다.**

- JVM 락([CONCURRENCY_LAB_NOTES.md 1절](../CONCURRENCY_LAB_NOTES.md#1-race-condition과-synchronized--reentrantlock-비관적-락)): 락은 JVM 메모리에, 실제 데이터는 DB에 — 애초에 프로세스 경계를 못 넘어서 다중 서버에선 무용지물이었다.
- Redis 분산 락([REDIS_LAB_NOTES.md 1~2절](../REDIS_LAB_NOTES.md)): 락은 Redis에, 실제 데이터는 DB에. 이 둘은 **별개의 시스템**이다. "Redis에서 락을 잡는다"와 "DB 트랜잭션을 커밋한다"는 원자적으로 묶여 있지 않다 — 락을 잡은 직후 서버가 죽거나, 락의 lease가 예상보다 일찍 만료되거나, Redis 자체에 장애가 나면, "락은 잡았다고 착각했는데 실제로는 두 트랜잭션이 동시에 DB를 건드리는" 정합성 갭이 이론적으로 열린다.

반면 DB 레벨 락은 **락과 데이터가 같은 트랜잭션 경계 안에 있다.** 락을 거는 것도, 데이터를 바꾸는 것도, 커밋하는 것도 전부 하나의 원자적 단위다. 별도 인프라(Redis 클러스터 등)를 추가로 운영하지 않아도, 이미 데이터가 있는 DB의 트랜잭션 보장을 그대로 빌려 쓸 수 있다는 게 가장 큰 강점이다.

> **면접 답변 포인트**: "Redis 분산 락은 락 서버와 데이터 저장소가 분리되어 있어서, 락 획득과 데이터 커밋 사이에 장애가 끼어들면 정합성이 깨질 여지가 이론적으로 있습니다. DB 레벨 락은 락 자체가 트랜잭션의 일부이기 때문에, 데이터가 있는 바로 그 자리에서 원자성이 보장됩니다. 그래서 저는 '이 자원의 진실은 결국 DB에 있다'고 할 수 있는 경우엔 별도 인프라 없이 DB 락을 우선 고려하고, DB만으로는 감당 안 되는 트래픽 규모나 DB 외부 자원까지 아울러야 할 때 Redis 분산 락을 추가로 검토합니다."

### PostgreSQL의 MVCC — "읽기는 아무도 안 막는다"

PostgreSQL은 **MVCC(Multi-Version Concurrency Control)** 로 동시성을 관리한다. 핵심 아이디어는 "쓰기 때문에 읽기를 기다리게 하지 않는다"는 것이다.

- 행을 UPDATE하면 기존 행을 그 자리에서 덮어쓰는 게 아니라, **새로운 버전(tuple)을 추가**하고 예전 버전은 "죽은 튜플(dead tuple)"로 남긴다 (나중에 `VACUUM`이 정리한다).
- 각 트랜잭션은 자신이 시작된 시점(정확히는 READ COMMITTED 기준으로 각 SQL 문장이 시작된 시점)의 스냅샷을 본다. 그래서 다른 트랜잭션이 아직 커밋하지 않은 변경은 안 보이고, 이미 커밋된 데이터를 읽는 데는 락이 필요 없다.
- 결과적으로 **읽기는 쓰기를 막지 않고, 쓰기는 읽기를 막지 않는다.** 오직 같은 행을 동시에 **쓰려는(write-write)** 트랜잭션끼리만 충돌하고, 그 경우 뒤에 온 트랜잭션은 앞선 트랜잭션이 커밋(또는 롤백)할 때까지 대기한다.

이게 정확히 [NoLockStockService](../src/main/java/com/dev/lab/db/NoLockStockService.java)에서 재현한 문제의 원인이다 — 두 트랜잭션이 "락 없이" 같은 행을 읽으면 MVCC 덕분에 둘 다 아무 방해 없이 읽기에 성공하지만, 이후 각자 계산한 값으로 UPDATE를 시도하면 그제서야 write-write 충돌이 나면서 뒤에 온 트랜잭션이 대기하다가, 앞선 값을 그대로 덮어써버리는 Lost Update가 발생한다. "동시에 읽는 것"까지는 막지 않는 게 MVCC의 장점이자, 애플리케이션이 명시적으로 락을 걸지 않으면 정합성이 깨지는 이유이기도 하다.

---

## 2. JPA 비관적 락 (Pessimistic Lock)

### Problem — 읽기부터 막아야 확실하다

MVCC는 읽기 자체는 안 막아준다고 했다. 충돌이 자주 나는 자원(인기 상품 재고, 선착순 쿠폰 등)이라면, "일단 읽게 해주고 쓸 때 충돌 나면 그때 처리"하는 전략보다 "애초에 읽는 시점부터 다른 트랜잭션을 막아버리는" 전략이 더 확실하고 예측 가능하다.

### Solution — `SELECT ... FOR UPDATE`

JPA의 `LockModeType.PESSIMISTIC_WRITE`는 SQL의 `SELECT ... FOR UPDATE`로 변환된다.

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select p from ProductStock p where p.id = :id")
Optional<ProductStock> findByIdWithPessimisticLock(@Param("id") Long id);
```

이 쿼리로 행을 조회하는 순간, PostgreSQL은 그 행에 배타적 락을 건다. 다른 트랜잭션이 같은 행을 `FOR UPDATE`로 조회하려 하면 — 심지어 일반 `UPDATE`를 시도해도 — **락을 쥔 트랜잭션이 커밋하거나 롤백할 때까지 그냥 대기**한다. [PessimisticLockStockService](../src/main/java/com/dev/lab/db/PessimisticLockStockService.java)가 이 락을 잡은 채로 재고를 조회 → 감소 → 커밋까지 마치면, 다음 트랜잭션이 그제서야 락을 넘겨받는다.

비유하면 도서관 열람실 문에 아예 자물쇠를 걸어버리는 것과 같다 — 안에 누가 있는지 확인할 필요도 없이, 문이 잠겨 있으면 무조건 기다린다. 확실하지만, 그 사이 다른 사람은 아무것도 못 한다.

이 방식의 장점은 **애플리케이션 코드에 재시도 로직이 필요 없다**는 것이다. 락을 못 잡으면 그냥 대기하다가 순서가 오면 자동으로 진행되기 때문에, [PessimisticLockStockService](../src/main/java/com/dev/lab/db/PessimisticLockStockService.java) 코드에는 예외 처리나 반복문이 전혀 없다.

### 데드락(Deadlock) 위험과 고려사항

비관적 락의 가장 큰 트레이드오프는 데드락이다. 트랜잭션 A가 행 1을 잠그고 행 2를 기다리는 동안, 트랜잭션 B는 행 2를 잠그고 행 1을 기다리면 — 둘 다 영원히 서로를 기다리는 교착 상태가 된다.

- PostgreSQL은 데드락을 **자동으로 감지**해서, 둘 중 하나의 트랜잭션을 강제로 롤백시키고 `deadlock detected` 에러를 던진다 — 무한정 멈춰 있지는 않는다.
- 하지만 애플리케이션은 이 에러를 받아 처리(로그, 재시도, 사용자 안내)할 준비가 되어 있어야 한다.
- 실무에서 데드락을 애초에 줄이는 방법: **여러 행을 잠글 때 항상 같은 순서로 잠근다**(예: ID 오름차순), 락을 쥐는 트랜잭션의 범위를 최대한 짧게 유지한다, 필요하면 `lock_timeout`을 설정해 "이 정도 기다렸는데 안 되면 포기"하게 만든다 — [ReentrantLock의 `tryLock(timeout)`](../CONCURRENCY_LAB_NOTES.md#synchronized-대신-reentrantlock을-쓰는-이유--데드락-방지)과 정확히 같은 사상이다.

> **면접 답변 포인트**: "PESSIMISTIC_WRITE는 SELECT ... FOR UPDATE로 행에 배타적 락을 걸어, 충돌 가능성이 높은 상황에서도 재시도 로직 없이 확실하게 순서를 보장합니다. 대신 여러 자원을 동시에 잠그는 로직에서는 데드락 가능성을 항상 염두에 둬야 해서, 저는 잠그는 순서를 일관되게 정하고 트랜잭션 범위를 최대한 짧게 유지하는 걸 원칙으로 합니다."

---

## 3. JPA 낙관적 락 (Optimistic Lock) & Retry 전략

### Problem — 매번 잠그는 건 낭비일 수도 있다

비관적 락은 확실하지만, 충돌이 실제로는 드물게 일어나는 자원(예: 게시글 수정, 회원 정보 갱신)까지 매번 `FOR UPDATE`로 잠그면, 잠글 필요도 없었던 트랜잭션들까지 불필요하게 순서를 기다리게 된다.

### Solution — `@Version`으로 "커밋 시점에만" 확인한다

메모리 기반 낙관적 락([CONCURRENCY_LAB_NOTES.md 4절](../CONCURRENCY_LAB_NOTES.md#4-메모리-기반-optimistic-lock-낙관적-락))과 원리는 완전히 같다. 다른 점은 버전 비교를 애플리케이션 코드가 아니라 **JPA/Hibernate가 SQL 레벨에서 자동으로** 해준다는 것이다.

```java
@Entity
public class OptimisticProductStock {
    // ...
    @Version
    private Long version;
}
```

`@Version` 필드가 있는 엔티티를 수정하면, Hibernate는 `UPDATE ... SET quantity = ?, version = version + 1 WHERE id = ? AND version = ?` 형태의 SQL을 만든다. 내가 읽었던 시점의 버전이 `WHERE` 절에 그대로 들어가기 때문에, 그 사이 다른 트랜잭션이 먼저 커밋해서 버전이 바뀌었다면 이 UPDATE는 **0건 반영**되고, Hibernate는 이걸 감지해서 `ObjectOptimisticLockingFailureException`을 던진다.

[OptimisticProductStockRepository](../src/main/java/com/dev/lab/db/OptimisticProductStockRepository.java)에서 `@Lock(LockModeType.OPTIMISTIC)`을 추가로 명시한 이유도 짚고 넘어갈 만하다.

```java
@Lock(LockModeType.OPTIMISTIC)
@Query("select p from OptimisticProductStock p where p.id = :id")
Optional<OptimisticProductStock> findByIdWithOptimisticLock(@Param("id") Long id);
```

`@Version` 자체는 "이 엔티티가 실제로 수정될 때"만 자동으로 버전을 체크한다. `LockModeType.OPTIMISTIC`을 명시하면, 설령 이 엔티티를 이번 트랜잭션에서 수정하지 않았더라도 **커밋 시점에 버전이 그대로인지 한 번 더 검증**한다 — "이 값을 읽고 다른 계산에 활용했는데, 그 사이 원본이 바뀌었으면 안 된다"는 읽기 일관성까지 챙기고 싶을 때 쓰는 옵션이다.

### Retry — Facade 패턴으로 self-invocation을 피한다

버전 충돌은 "실패"가 아니라 "재시도해야 한다는 신호"다. 그런데 재시도 로직을 어디에 둘지가 은근히 까다롭다.

```java
@Service
public class OptimisticLockStockService {
    @Transactional
    public void decrease(Long id, Long amount) { ... }
}
```

`@Transactional`은 스프링이 만든 **프록시 객체**를 통해서만 동작한다. 만약 `decrease()` 메서드 안에서 재시도를 위해 `this.decrease(...)`를 다시 호출하면, 이건 프록시를 거치지 않는 **self-invocation**이라 `@Transactional`이 통째로 무시된다 — 실패한 트랜잭션이 롤백조차 안 된 채로 다음 시도가 겹쳐 들어갈 수 있는 위험한 상태다.

그래서 재시도는 트랜잭션이 걸리지 않은 **별도의 빈**에서, 트랜잭션이 걸린 서비스를 매번 새로 호출하는 방식으로 분리했다.

```java
@Component
public class OptimisticLockStockFacade {

    private static final int MAX_RETRY = 200;
    private final OptimisticLockStockService optimisticLockStockService;

    public void decreaseWithRetry(Long id, Long amount) {
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            try {
                optimisticLockStockService.decrease(id, amount);  // 별도 빈 호출 -> 매번 새 트랜잭션
                return;
            } catch (ObjectOptimisticLockingFailureException e) {
                // 충돌 -> 다음 시도에서 최신 버전을 다시 조회
            }
        }
        throw new IllegalStateException("최대 재시도 횟수를 초과했습니다.");
    }
}
```

`OptimisticLockStockFacade`는 `@Transactional`이 없는 평범한 빈이고, `optimisticLockStockService.decrease(...)`는 **다른 빈을 호출**하는 것이므로 스프링 프록시를 정상적으로 거쳐 매 시도마다 독립된 트랜잭션이 생긴다. 실패한 트랜잭션은 깔끔하게 롤백되고, 다음 루프에서 최신 버전을 다시 읽어 재시도한다.

### 충돌이 적을 때의 성능적 이점

낙관적 락은 읽기~계산 구간 동안 아무도 대기시키지 않는다. 충돌이 드문 자원이라면 대부분의 요청이 재시도 없이 한 번에 성공하기 때문에, 매번 락을 거는 비관적 락보다 전체 처리량이 높다. 다만 이건 "충돌이 드물 때" 이야기다 — 5절에서 실제로 충돌이 극심한 상황을 실측해보면 이 전제가 깨졌을 때 어떤 일이 벌어지는지 확인할 수 있다.

> **면접 답변 포인트**: "@Version은 UPDATE 문의 WHERE 절에 버전을 실어서, 그 사이 다른 트랜잭션이 먼저 커밋했으면 0건 반영되고 ObjectOptimisticLockingFailureException으로 이어지는 방식입니다. 재시도 로직을 짤 때 가장 흔히 하는 실수가 같은 빈 안에서 재시도 루프를 도는 건데, 이러면 self-invocation 때문에 @Transactional 프록시가 적용되지 않아 실패한 트랜잭션이 제대로 롤백되지 않을 수 있습니다. 그래서 저는 재시도를 트랜잭션 없는 파사드 빈으로 분리해서, 매 시도가 독립된 트랜잭션으로 열리고 실패 시 확실히 롤백되게 합니다."

---

## 4. DB 락 vs Redis 분산 락 선택 기준

| 기준 | DB 락 (Pessimistic/Optimistic) | Redis 분산 락 (Redisson) |
|---|---|---|
| 대상 데이터 | DB 안에 있는 데이터 | DB 안/밖 어디든 (외부 API 호출 조율 등도 가능) |
| 인프라 복잡도 | 추가 인프라 불필요 (이미 있는 DB 활용) | Redis 클러스터 별도 운영/모니터링 필요 |
| 정합성 보장 | 락과 데이터가 한 트랜잭션 — 강함 | 락(Redis)과 데이터(DB)가 분리 — 이론상 갭 존재 |
| DB 부하 | 락 경합이 그대로 DB 커넥션/트랜잭션 부하로 직결 | DB 앞단에서 트래픽을 걸러줘 DB 부하 완화 가능 |
| 트래픽 규모 확장 | DB가 병목이 되기 쉬움 (커넥션 풀 한계) | 애플리케이션 서버를 얼마든지 늘려도 Redis가 조율 |
| 여러 마이크로서비스 간 조율 | 어려움 (서비스마다 DB가 다를 수 있음) | 자연스러움 (Redis를 공용 중재자로 사용) |
| 대표 사용처 | 재고 차감, 포인트 적립처럼 "DB 트랜잭션 하나로 끝나는" 작업 | 여러 서비스에 걸친 분산 트랜잭션, DB 부하를 줄이고 싶은 고트래픽 API |

**실무 판단 기준**: "이 작업이 DB 트랜잭션 하나로 끝나는가?"가 첫 번째 질문이다. 끝난다면 별도 인프라 없이 DB 락(정합성이 필요하면 비관적, 충돌이 드물면 낙관적)으로 충분한 경우가 많다. 반면 락을 거는 동안 외부 API를 호출하거나, 여러 마이크로서비스의 자원을 동시에 조율해야 하거나, DB 커넥션 풀 자체가 병목이 될 만큼 트래픽이 크다면 Redis 분산 락으로 DB 앞단에서 트래픽을 걸러주는 게 유리하다.

> **면접 답변 포인트**: "DB 락은 별도 인프라 없이 강한 정합성을 얻을 수 있지만, 락 경합이 심해지면 DB 커넥션 풀과 트랜잭션 자체가 병목이 됩니다. Redis 분산 락은 DB 앞단에서 트래픽을 조율해 DB 부하를 줄이고 여러 서비스에 걸친 자원도 다룰 수 있지만, 락과 데이터가 분리되어 있어 정합성 보장이 DB 락보다 상대적으로 약하고 별도 인프라 운영 비용이 듭니다. 그래서 재고 차감처럼 DB 트랜잭션 하나로 끝나는 작업은 DB 락을 우선 검토하고, 그걸로 감당이 안 되는 트래픽이거나 DB 외부 자원까지 조율해야 하면 Redis로 넘어갑니다."

---

## 5. 실습 테스트 결과 분석

[StockConcurrencyTest](../src/test/java/com/dev/lab/db/StockConcurrencyTest.java)는 재고 100개를 100개 스레드가 각각 1개씩 동시에 차감하도록 구성했다 — [Redis 분산 락 실습](../REDIS_LAB_NOTES.md#4-실습-테스트-결과-분석)과 완전히 같은 조건이라, 세 가지 락 전략을 나란히 비교할 수 있다.

```
[NoLockStockService]          기대 재고: 0 / 실제 재고: 94 / 소요 시간:  414ms
[PessimisticLockStockService] 기대 재고: 0 / 실제 재고:  0 / 소요 시간:  856ms
[OptimisticLockStockFacade]   기대 재고: 0 / 실제 재고:  0 / 최종 버전: 100 / 소요 시간: 2302ms
```

### 5-1. 락 미적용 — 100번 중 94번이 증발했다

`NoLockStockService`는 100번의 감소 요청 중 **단 6번만 반영**됐다(100 - 94 = 6). [1절](#1-db-레벨-동시성-제어의-필요성-및-postgresql-특징)에서 설명한 MVCC의 특징대로, 서로 다른 트랜잭션들이 커밋 전 상태를 동시에 읽어버리고 각자 계산한 값으로 덮어쓴 결과다. JVM 메모리 레벨의 Lost Update(약 75% 유실, [CONCURRENCY_LAB_NOTES.md 1절](../CONCURRENCY_LAB_NOTES.md))보다도 유실률이 높게 나온 것이 눈에 띄는데, DB 트랜잭션은 네트워크 왕복과 커넥션 풀 대기를 포함해 "읽기~쓰기 사이의 틈"이 순수 인메모리 `count++`보다 훨씬 넓기 때문이라고 해석할 수 있다. 틈이 넓을수록 그 틈에 다른 트랜잭션이 끼어들 여지도 커진다.

### 5-2. 비관적 락 — 정확하고, 상대적으로 빠르다 (856ms)

100개 트랜잭션이 `FOR UPDATE`로 완전히 직렬화되어 재고가 정확히 0으로 떨어졌다. 소요 시간(856ms)은 100개의 짧은 트랜잭션(조회 → 감소 → 커밋)이 줄 서서 처리된 시간으로 이해하면 된다 — 대기는 하지만, 대기가 끝나면 곧바로 진행되고 재시도가 전혀 없다.

### 5-3. 낙관적 락 + 재시도 — 정확하지만, 비관적 락보다 3배 가까이 느리다 (2302ms)

결과는 역시 정확히 0이고, 최종 버전이 정확히 100이라는 것도 확인할 수 있다(100번의 성공적인 커밋이 있었다는 증거). 하지만 소요 시간은 비관적 락의 거의 3배다.

이건 **낙관적 락이 원래 잘하는 상황이 아니기 때문**이다. [3절](#충돌이-적을-때의-성능적-이점)에서 짚었듯 낙관적 락은 "충돌이 드문" 상황에 유리한데, 지금 조건은 정반대다 — 재고 100개를 100개 스레드가 동시에 노리는 건 사실상 "충돌이 보장된" 상황이다. 거의 모든 시도가 한 번쯤은 버전 충돌을 겪고, `OptimisticLockStockFacade`가 실패할 때마다 트랜잭션을 롤백하고 최신 버전을 다시 읽어 처음부터 재시도한다. 이 재시도 하나하나가 또 하나의 DB 왕복이므로, 총 소요 시간에 "성공한 100번의 커밋" 외에 "실패해서 버려진 시도들"의 비용까지 고스란히 쌓인다.

**즉 이 결과는 낙관적 락이 나쁘다는 뜻이 아니라, 이 실습이 일부러 낙관적 락에 가장 불리한 조건(초고경합)을 골랐다는 뜻이다.** 실무에서 "동시에 같은 값을 두고 100명이 경쟁하는" 상황(예: 선착순 한정 수량 이벤트)이라면 이 실측 결과 그대로 비관적 락이 적합하고, 반대로 "가끔 두 사람이 동시에 같은 게시글을 수정하는" 정도의 낮은 충돌 빈도라면 낙관적 락이 대기 없이 훨씬 빠르게 처리된다.

### 5-4. 세 가지 락 계층을 한 줄로 비교하면

같은 "100개 동시 요청, 정합성 보장" 문제를 계층별로 풀어본 결과를 모아보면 이렇다.

| 계층 | 구현 | 소요 시간 | 비고 |
|---|---|---|---|
| JVM 메모리 락 | [ReentrantLockCounter](../CONCURRENCY_LAB_NOTES.md#1-race-condition과-synchronized--reentrantlock-비관적-락) | 수 ms | 네트워크 왕복 없음, 가장 빠름 |
| Redis 분산 락 | [RedissonLockStockService](../REDIS_LAB_NOTES.md#4-실습-테스트-결과-분석) | 약 1044ms | Redis와의 네트워크 왕복 100회 |
| DB 비관적 락 | [PessimisticLockStockService](../src/main/java/com/dev/lab/db/PessimisticLockStockService.java) | 856ms | DB와의 네트워크 왕복 100회, 트랜잭션 오버헤드 포함 |
| DB 낙관적 락(초고경합) | [OptimisticLockStockFacade](../src/main/java/com/dev/lab/db/OptimisticLockStockFacade.java) | 2302ms | 실패한 재시도까지 DB 왕복 비용에 포함 |

계층이 하나씩 늘어날 때마다(메모리 → 네트워크 너머의 Redis/DB) 소요 시간이 큰 폭으로 늘어나는 걸 볼 수 있다 — **락을 어디에 두느냐의 선택은 결국 "얼마나 강한 정합성을, 얼마의 지연 비용을 내고 살 것인가"의 트레이드오프**라는 걸 세 문서에 걸친 실측으로 확인한 셈이다.

---

## 한 장 요약

| 개념 | 핵심 아이디어 | 이 랩에서 확인한 것 |
|---|---|---|
| DB 락의 존재 이유 | 락과 데이터가 같은 트랜잭션 경계 안에 있어 정합성 갭이 없다 | 별도 인프라 없이 강한 정합성 확보 |
| PostgreSQL MVCC | 읽기는 쓰기를 막지 않고, write-write만 충돌한다 | 락 없는 조회는 항상 성공, UPDATE 시점에만 경합 발생 |
| 비관적 락 (FOR UPDATE) | 읽는 순간부터 배타적으로 잠근다 | 100개 동시 요청 → 정확히 0, 856ms, 재시도 불필요 |
| 낙관적 락 (@Version) | 커밋 시점에만 버전을 비교한다 | 100개 동시 요청 → 정확히 0, 2302ms(초고경합이라 재시도 누적) |
| Facade 재시도 패턴 | self-invocation을 피해 매 재시도를 새 트랜잭션으로 | `ObjectOptimisticLockingFailureException` 캐치 후 별도 빈 재호출 |
| DB 락 vs Redis 락 | DB 트랜잭션 하나로 끝나면 DB 락, 아니면 Redis | 인프라 복잡도·트래픽 규모·정합성 강도로 트레이드오프 판단 |

이 문서는 [CLAUDE.md](../CLAUDE.md) 로드맵의 2단계(Spring Boot 심화) 실습 결과이며, 실제 코드는 `com.dev.lab.db` 패키지에 있다. 함께 보면 좋은 문서: [CONCURRENCY_LAB_NOTES.md](../CONCURRENCY_LAB_NOTES.md)(JVM 메모리 락), [REDIS_LAB_NOTES.md](../REDIS_LAB_NOTES.md)(Redis 분산 락).
