# Update: 26.08.11

---
# 선착순 쿠폰 발급 시스템의 재고 초과 발급 (Lost Update & Connection Pool Exhaustion)

## 1. 개요 및 문제 상황
- **시스템 구조**:
  ```
  Client → Nginx (LB) → Spring Boot App (인스턴스 3대) → MySQL (coupon_stock 테이블)
  ```
  ```java
  @Transactional
  public void issueCoupon(Long userId) {
      CouponStock stock = couponStockRepository.findById(1L).orElseThrow();
      if (stock.getRemaining() > 0) {
          stock.decrease();  // remaining -= 1
          couponRepository.save(new Coupon(userId));
      } else {
          throw new CouponSoldOutException();
      }
  }
  ```
- **발생 문제**: "선착순 1,000명 한정 쿠폰" 이벤트에서 실제로는 1,047장이 발급됨. 초당 수천 건의 동시 요청이 앱 서버 3대에 분산 유입되는 상황에서 재고 정합성이 깨짐.

## 2. 레이어별 원인 분석 및 CS 개념
- **문제 발생 레이어**: Application (락 없는 read-modify-write 로직) + DB (트랜잭션 격리 수준의 한계)
  - 네트워크 지연은 원인이 아님 — 인스턴스가 1대, 스레드 2개뿐이어도 동일하게 재현됨.
- **관련 핵심 CS 원리**:
  - **Check-Then-Act / Lost Update**: "읽기 → 조건 판단 → 쓰기" 3단계가 원자적이지 않으면, 두 트랜잭션이 같은 시점에 같은 값을 읽고 각자 감소시켜 하나의 갱신이 유실됨.
  - **MVCC와 격리 수준의 한계**: MySQL 기본 격리 수준인 REPEATABLE READ는 "한 트랜잭션 내에서 같은 SELECT를 반복해도 같은 결과가 나오는 것"만 보장할 뿐, "서로 다른 트랜잭션이 동시에 같은 row를 읽고 각자 쓰는 것"은 막지 못함. 일반 SELECT는 락을 걸지 않는 non-locking read이기 때문.
  - **JVM 메모리 비공유**: 앱 서버가 여러 대(프로세스)로 분리되면 `synchronized`/`ReentrantLock` 같은 인메모리 락은 힙 메모리를 공유하지 않으므로 프로세스 경계를 넘지 못함. 인스턴스가 1대뿐이라면 인메모리 락만으로도 해결 가능.

## 3. 해결 방안 및 Trade-off

### 방안 A: DB 원자적 조건부 UPDATE (`UPDATE stock SET remaining = remaining - 1 WHERE remaining > 0`)
- **장점**: SELECT 왕복 없이 단일 SQL 문으로 읽기·판단·쓰기가 원자적으로 처리됨. 락 보유 시간이 해당 SQL 실행 찰나로 최소화되어 세 방식 중 처리량(throughput)이 가장 높음.
- **단점/한계**: 복잡한 비즈니스 로직(여러 테이블 갱신, 외부 API 호출 등)을 같은 원자적 단위로 묶기 어려움. 단순 카운터형 갱신에 적합.

### 방안 B: DB 비관적 락 (`SELECT ... FOR UPDATE`)
- **장점**: 트랜잭션 범위 안에서 복잡한 로직(조건 판단 + 여러 테이블 갱신)을 안전하게 처리 가능.
- **단점/한계**: `SELECT FOR UPDATE` 시점부터 트랜잭션 커밋 시점까지 row lock을 계속 보유 — 그 사이에 실행되는 애플리케이션 로직 길이만큼 락 보유 시간이 늘어나 방안 A보다 처리량이 낮음. 대기 요청이 늘면 **커넥션 풀 고갈**로 이어질 수 있음(4장 참고).

### 방안 C: 분산 락 (Redis/Redisson `RLock`)
- **장점**: 여러 인스턴스, 여러 리소스(DB 외 캐시 등)에 걸친 락을 하나의 중재자로 통일 가능. 앱 로직 자유도가 가장 높음.
- **단점/한계**: 요청마다 `앱 → Redis(락 획득) → DB(조회/갱신) → Redis(락 해제)`로 네트워크 홉이 가장 많아 세 방식 중 처리량이 가장 낮음. Redis 장애/락 TTL 만료 시 정합성 리스크 추가.

**처리량 기준 우열**: 방안 A(원자적 UPDATE) > 방안 B(비관적 락) > 방안 C(분산 락)

## 4. 심화: 비관적 락 선택 시 발생하는 2차 장애 (Connection Pool Exhaustion → Cascading Failure)

**추가 조건**: 방안 B(비관적 락)를 채택했고, 이벤트 오픈 순간 초당 10만 건이 유입되는데 HikariCP 커넥션 풀 크기는 50이라고 가정.

- 락을 먼저 획득한 요청 하나가 처리되는 동안, 나머지 요청들은 같은 row의 락을 기다리며 각자 DB 커넥션을 하나씩 점유한 채 대기 → **Connection Pool Exhaustion**.
- 대기가 `connectionTimeout`(기본 30초)을 넘기면 요청은 예외로 실패하지만, 그 사이 이 요청을 처리하던 WAS(Tomcat)의 요청 스레드도 함께 블로킹됨 → Tomcat 스레드 풀도 점차 잠식되는 **Thread Starvation** 상태에 빠짐.
- 만약 이 커넥션 풀이 쿠폰 API 전용이 아니라 로그인·상품 조회 등 **다른 API와 공유**되고 있었다면, 쿠폰 발급과 무관한 기능까지 커넥션을 못 받아 함께 타임아웃 → **Cascading Failure(연쇄 장애)**. 사용자 입장에서는 "쿠폰 페이지가 느리다"가 아니라 "사이트 전체가 마비됐다"로 체감됨.
- 원인(쿠폰 API의 락 경합)과 증상(전혀 무관한 기능의 다운)이 분리되어 나타나는 것이 실무 장애 대응을 어렵게 만드는 핵심 포인트.
- **완화 방향**: Bulkhead 패턴 — 중요도/기능별로 커넥션 풀 자체를 분리해, 특정 기능의 자원 고갈이 전체 서비스로 전파되지 않도록 격리.

## 5. 기술 면접 대비 요약 (Key Takeaway)
- **Q. 동시에 여러 트랜잭션이 재고를 차감할 때 왜 초과 판매(오버셀)가 발생하나요? 어떻게 막나요?**
- **A.** "읽고 판단하고 쓰는" 로직이 원자적이지 않으면 두 트랜잭션이 같은 값을 읽고 각자 갱신해 하나의 갱신이 유실되는 Lost Update가 발생한다(격리 수준을 올려도 non-locking read인 이상 방지되지 않음). 해결책으로는 원자적 조건부 UPDATE(가장 가볍다), 비관적 락(`SELECT FOR UPDATE`, 복잡한 로직에 적합하지만 락 보유 시간이 길다), 분산 락(멀티 인스턴스·멀티 리소스에 적합하지만 네트워크 홉이 늘어 가장 느리다) 중 트래픽 특성에 맞게 선택한다. 다만 비관적 락처럼 커넥션을 오래 붙잡는 방식은 고트래픽 상황에서 커넥션 풀 고갈로 이어져, 쿠폰 API와 무관한 기능까지 함께 무너지는 연쇄 장애로 번질 수 있으므로 Bulkhead로 자원을 격리하는 것이 중요하다.

## 복습 노트 — 내가 틀렸던 것
### 코드 (구현 세션)
- **Q. Spring Data JPA 쿼리의 파라미터 바인딩에 아무 `@Param`이나 가져다 써도 될까?** → 안 된다. `io.lettuce.core.dynamic.annotation.Param`(Redis 클라이언트의 애노테이션)을 썼더니 Spring Data가 이를 무시하고 컴파일러의 `-parameters` 옵션에 의존한 이름 매칭으로 우연히 동작했다. 나중에 올바른 `org.springframework.data.repository.query.Param`으로 바꾸면 그 순간 깨질 수 있는 상태였다.
- **Q. `JpaRepository`가 이미 제공하는 `findById`를 커스텀 `@Query`로 재정의할 필요가 있을까?** → 없다. 불필요한 재정의였고, 그 안에 `@Param` 값(`"id"`)과 쿼리의 named parameter(`:stockId`)가 불일치하는 버그까지 숨어 있었다.
- **Q. 안 쓰는 애노테이션을 지울 때 메서드 파라미터 선언까지 같이 지워도 될까?** → 안 된다. `@Param` 애노테이션만 떼어내야 했는데 파라미터 선언 자체를 지워서, 그 메서드를 호출하는 다른 코드와 시그니처가 안 맞는 컴파일 에러가 났다.
---
