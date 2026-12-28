# Update: 26.08.27

---
# 계좌 이체 시스템의 데드락 (DB Deadlock)

## 1. 개요 및 문제 상황
- **시스템 구조**:
  ```
  Client → Spring Boot App → MySQL (accounts 테이블, InnoDB)
  ```
  ```java
  @Transactional
  public void transfer(Long fromAccountId, Long toAccountId, BigDecimal amount) {
      Account from = accountRepository.findByIdWithLock(fromAccountId); // SELECT ... FOR UPDATE
      Account to = accountRepository.findByIdWithLock(toAccountId);     // SELECT ... FOR UPDATE
      from.withdraw(amount);
      to.deposit(amount);
  }
  ```
  (Lost Update는 시나리오 1의 교훈대로 비관적 락으로 이미 방지된 상태)
- **발생 문제**: 같은 두 계좌 사이에서 반대 방향 이체(A→B, B→A)가 거의 동시에 들어올 때만 간헐적으로 `Deadlock found when trying to get lock; try restarting transaction` 에러 발생.

## 2. 레이어별 원인 분석 및 CS 개념
- **문제 발생 레이어**: App(락 획득 순서 설계) + DB(락 대기 큐, 데드락 감지)
- **관련 핵심 CS 원리**:
  - **락 획득 순서와 순환 대기(Circular Wait)**: 코드가 파라미터 순서(`from` 먼저, `to` 나중)대로 락을 걸기 때문에, A→B 요청은 "A 먼저, B 나중", B→A 요청은 "B 먼저, A 나중" 순으로 락을 시도함. 두 트랜잭션이 각각 첫 번째 락만 잡은 찰나에 겹치면:
    ```
    스레드1(A→B): A 잠금 성공 → B 잠금 시도(대기, 스레드2가 보유)
    스레드2(B→A): B 잠금 성공 → A 잠금 시도(대기, 스레드1이 보유)
    ```
    서로가 서로를 영원히 기다리는 순환 대기 상태가 되며, 이것이 데드락의 정의 그 자체. "간헐적"인 이유는 이 정확한 타이밍(둘 다 첫 번째 락만 잡은 그 좁은 시간창)이 겹칠 때만 발생하기 때문.
  - **분산 락으로의 전환은 해결책이 아님**: 이 문제는 "어떤 시스템(DB냐 Redis냐)이 락을 관리하느냐"가 아니라 "두 락을 어떤 순서로 잡느냐"의 문제. 락 구현체를 바꿔도 획득 순서가 여전히 요청 방향에 따라 갈리면 동일한 순환 대기가 재현됨.

## 3. 해결 방안 및 Trade-off

### 방안 A: Lock Ordering (락 순서 정렬)
- **동작 방식**: 계좌 ID처럼 두 대상 사이에서 항상 비교 가능한 고유 값을 기준으로, **누가 from/to인지와 무관하게 항상 작은 값부터** 잠근다.
  ```java
  Long firstLockId  = Math.min(fromAccountId, toAccountId);
  Long secondLockId = Math.max(fromAccountId, toAccountId);
  Account first  = accountRepository.findByIdWithLock(firstLockId);
  Account second = accountRepository.findByIdWithLock(secondLockId);
  ```
  A→B든 B→A든 항상 같은 순서로 락을 걸게 되어, 순환 대기가 성립할 조건 자체가 사라짐.
- **장점**: 데드락의 필요조건(순환 대기)을 구조적으로 제거 — 근본 해결.
- **단점/한계**: 다른 트랜잭션(예: 배치 작업)이 같은 row를 다른 순서로 건드리면 여전히 드물게 발생 가능 → 방안 B와 병행 필요.

### 방안 B: 데드락 발생 시 재시도 (방어적 보완책)
- **동작 방식**: MySQL InnoDB는 데드락을 자동으로 감지해 한쪽 트랜잭션을 강제 롤백시킨다(`Deadlock found...` 예외). 애플리케이션이 이 예외를 잡아 짧은 대기 후 트랜잭션을 재시도한다.
- **장점**: 락 순서 정렬로도 못 막는 예외적 케이스에 대한 안전망.
- **단점/한계**: 예방이 아니라 사후 방어라 데드락 자체는 여전히 발생하며, 재시도 로직의 복잡도와 재시도 중 추가 지연이 생김.

### 참고: 락 획득 순서 ≠ 비즈니스 실행 순서
"포인트를 잔액보다 먼저 사용해야 한다" 같은 비즈니스 요구사항이 있어도 방안 A와 충돌하지 않는다. 두 row의 락을 **모두 획득한 순간부터는** 다른 트랜잭션이 그 row들을 건드릴 수 없으므로, 데드락 위험은 "락을 획득하는 순간"에만 존재하고 그 이후의 실행 순서와는 무관하다. 즉 "누구를 먼저 잠그느냐"(데드락 방지를 위한 기술적 규칙, ID 등 전역 비교 가능한 값 기준)와 "누구를 먼저 차감하느냐"(비즈니스 규칙)는 서로 다른 층위의 문제이며, 잠근 뒤에는 비즈니스 요구사항대로 자유롭게 실행 순서를 정하면 된다.
```java
Map<Long, Account> locked = Map.of(firstLockId, first, secondLockId, second);
Account pointsAccount  = locked.get(pointsAccountId);
Account balanceAccount = locked.get(balanceAccountId);

pointsAccount.usePoints(pointAmount);   // 비즈니스 순서: 포인트 먼저
balanceAccount.useBalance(cashAmount);  // 그 다음 잔액
```

## 4. 기술 면접 대비 요약 (Key Takeaway)
- **Q. 두 개 이상의 row에 락을 거는 트랜잭션에서 데드락은 왜 발생하고 어떻게 막나요?**
- **A.** 두 트랜잭션이 같은 두 row를 서로 다른 순서로 잠그려 할 때, 각자 첫 번째 락만 잡은 채 서로의 두 번째 락을 기다리는 순환 대기(Circular Wait)가 발생하면 데드락이 된다. 락을 관리하는 시스템(DB 락이냐 분산 락이냐)을 바꾸는 것은 해결책이 아니며, 근본 해결은 모든 트랜잭션이 항상 동일한 기준(예: PK 오름차순)으로 락을 획득하도록 순서를 통일하는 것이다(Lock Ordering). 이를 보완하기 위해 DB가 감지해 강제 롤백한 데드락 예외를 애플리케이션이 잡아 재시도하는 방어 로직을 함께 둔다. 락 획득 순서는 데드락 방지를 위한 기술적 규칙일 뿐이므로, 락을 모두 획득한 이후의 비즈니스 로직 실행 순서는 이와 무관하게 요구사항대로 정할 수 있다.
---

## 복습 노트 — 내가 틀렸던 것
### 코드 (구현 세션)
- **Q. `findByIdWithLock(id)`를 리포지토리에 선언할 때 무엇이 필요하고, 어디서 깨지기 쉬운가?** → 이름 규칙으로는 해석되지 않으니(`withLock` 프로퍼티를 찾다 컨텍스트 기동 실패) `@Query`로 JPQL을 직접 지정한다. JPQL은 `select *`가 아니라 엔티티 별칭을 조회하고, `:이름`은 메서드 파라미터 이름과 맞아야 한다(다르면 호출 시점에 실패). `FOR UPDATE`는 JPQL 문법이 아니라서 `@Lock(PESSIMISTIC_WRITE)`을 함께 붙여야 한다. (AccountRepository)
- **Q. 락 순서를 정할 때 계좌 ID(`Long`)를 `==`로 비교하면? 자기 이체(from == to)는?** → `Long`은 -128~127만 캐시된 같은 객체라 ID가 128 이상이면 같은 값도 `false`가 된다. `equals`를 쓰거나 원시 타입 `long`으로 받는다. 자기 이체는 락을 잡기 전에 맨 앞에서 거절(또는 no-op)한다. 입금만 하면 돈이 생긴다. (LockOrderingTransferService)
- **Q. 실패를 `if (optional.isPresent())`로 건너뛰거나, 데드락 예외를 잡은 뒤 숫자를 `return`하면?** → 호출자는 성공한 줄 아는 거짓 성공이 된다(테스트에서 "실패: 0"인데 잔액이 틀림). 실패는 `orElseThrow()`나 `throw e`로 드러낸다. `int`를 반환하는 메서드도 `throw`로 끝날 수 있다. 시도 횟수는 실패했을 때만 늘린다. `while (true)` 뒤에는 코드를 둘 수 없고, 조건이 있는 반복문이면 반복문 뒤에 `IllegalStateException`을 던진다. (NoOrderingTransferService, DeadlockRetryTransferService)
- **Q. 데드락 재시도에서 대기 없이 바로 재시도하거나, jitter 없이 고정·지수 대기만 하면?** → 함께 데드락을 낸 트랜잭션들이 같은 박자로 깨어나 다시 부딪혀 상한을 다 써버린다. 지수 백오프(`BASE << n`, 최대값으로 제한)로 상한을 정하고 `ThreadLocalRandom`으로 1~상한 중 무작위(full jitter)로 기다린다. `<<` 오른쪽은 곱할 값이 아니라 밀 칸 수이고, `nextLong(a, b)`의 b는 포함되지 않는다. (DeadlockRetryTransferService)
- **Q. `Thread.sleep`의 `InterruptedException`을 `throw ie`로 던지거나 빈 catch로 두면?** → 체크 예외라 메서드에 `throws` 선언 없이는 던질 수 없다. 빈 catch는 인터럽트 신호를 지워 종료 요청(`shutdownNow`)을 무시하고 재시도를 계속한다. `Thread.currentThread().interrupt()`로 플래그를 복구하고, 원래의 언체크 예외 `e`를 던진다. (DeadlockRetryTransferService)
