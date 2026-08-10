# 동시성 제어 실습 노트 (CONCURRENCY_LAB_NOTES)

이 문서는 `backend-practice-lab`에서 직접 코드로 재현하고 검증한 동시성 제어 개념들을 정리한 것이다. 이론을 외우기 위한 문서가 아니라, "왜 필요한가(Problem) → 어떻게 푸는가(Solution) → 무엇을 포기하는가(Trade-off)" 흐름으로, 면접에서 바로 써먹을 수 있게 정리했다.

각 절의 수치는 실제로 `./gradlew test`를 돌려서 나온 결과다. "이론상 이렇다"가 아니라 "내 컴퓨터에서 실제로 이렇게 깨졌다"는 증거를 남기는 것이 이 랩의 목적이다.

---

## 1. Race Condition과 Synchronized / ReentrantLock (비관적 락)

### Problem — 왜 100개 스레드가 count++ 하면 숫자가 씹힐까

`count++`는 코드 한 줄이지만 CPU 입장에서는 세 단계다.

1. **Read**: 현재 count 값을 읽는다 (예: 5)
2. **Modify**: 읽은 값에 1을 더한다 (6)
3. **Write**: 6을 다시 count에 써넣는다

비유하자면 회의실 화이트보드에 적힌 숫자를 두 사람이 동시에 고치는 상황이다.

- A가 화이트보드를 보고 "5"를 외운다 (Read)
- 그 순간 B도 화이트보드를 보고 "5"를 외운다 (Read)
- A가 "6"이라고 적는다 (Write)
- B도 자기가 외운 5에 1을 더한 "6"을 적는다 (Write) — **A가 적은 갱신은 그대로 증발**

두 사람 다 "1씩 늘렸다"고 믿지만 실제로는 1번만 반영됐다. 이게 Race Condition이고, 사라진 갱신을 **Lost Update**라고 부른다.

실제로 [PlainIntCounter](src/main/java/com/dev/lab/concurrent/PlainIntCounter.java)로 100개 스레드가 각각 1,000번씩(총 100,000번) `count++`를 하게 시켜보면:

```
[PlainIntCounter] 기대값: 100000 / 실제값: 45133 / 유실된 카운트: 54867
```

절반 넘게 증발한다. 스레드가 많을수록, CPU 코어가 많을수록 씹히는 비율은 더 커진다.

### Solution — 임계 구역(Critical Section)에 문지기를 세운다

`synchronized`와 `ReentrantLock`은 둘 다 "Read-Modify-Write 세 단계를 한 사람만 통과하게" 만든다. 화이트보드 앞에 문지기를 세워서, A가 다 쓰고 나가기 전까진 B를 못 들어오게 막는 것과 같다.

```java
// synchronized
public synchronized void increment() {
    count++;
}

// ReentrantLock — 락 획득/해제를 코드로 직접 제어
public void increment() {
    lock.lock();
    try {
        count++;
    } finally {
        lock.unlock();
    }
}
```

[ReentrantLockCounter](src/main/java/com/dev/lab/lock/ReentrantLockCounter.java)로 동일한 100,000번 테스트를 돌리면:

```
[ReentrantLockCounter] 기대값: 100000 / 실제값: 100000
```

한 명도 안 씹힌다.

### synchronized 대신 ReentrantLock을 쓰는 이유 — 데드락 방지

`synchronized`는 문지기가 자동이라 편하지만, 한 번 못 들어가면 **무한정** 기다린다. 어딘가에서 락을 쥔 채로 멈춰버리면(다른 락을 기다리다 서로 물리는 데드락 등) 뒤따라오는 스레드들도 영원히 대기한다.

`ReentrantLock`은 `tryLock(timeout)`으로 "이 정도 기다렸는데 안 되면 포기하고 다른 걸 하자"는 선택지를 준다.

```java
if (!lock.tryLock(timeoutMillis, TimeUnit.MILLISECONDS)) {
    return false; // 포기하고 실패 응답, 재시도 큐 등록 등으로 빠진다
}
```

[TimeoutLockResource](src/main/java/com/dev/lab/lock/TimeoutLockResource.java) 테스트에서, 한 스레드가 자원을 500ms 동안 붙잡고 있을 때 다른 스레드가 100ms만 기다려보게 하면:

```
[TimeoutLockResource] 락 획득 여부: false / 대기 시간: 101ms
```

100ms만 버티다가 정확히 포기한다. 무한 대기 대신 "실패"라는 결과를 받아서 상위 로직이 재시도하든 에러를 내든 선택할 수 있게 된다.

> **면접 답변 포인트**: "synchronized는 간단하지만 무한 대기라 데드락에 취약합니다. ReentrantLock은 tryLock(timeout)으로 대기 시간을 제한해 데드락 가능성을 줄이고, 공정성(fair) 옵션이나 락 상태 조회(`isLocked()`) 같은 세밀한 제어도 가능합니다. 대신 lock()과 unlock()을 직접 짝지어야 해서 try-finally를 빼먹으면 락이 영원히 안 풀리는 버그가 생길 수 있다는 트레이드오프가 있습니다."

---

## 2. AtomicInteger vs LongAdder (락-프리 원자적 연산)

### Problem — 줄을 세우는 것 자체가 비용이다

락은 확실하지만 공짜가 아니다. 스레드가 락을 못 얻으면 운영체제 스케줄러가 그 스레드를 재우고(Blocking), 나중에 깨워서 다시 스케줄링한다. 이 **컨텍스트 스위칭** 비용이 생각보다 크다. 카운터 하나 증가시키자고 스레드를 재웠다 깨우는 건 낭비다.

### Solution — CAS: "내가 본 값이 아직 맞으면 바꿔줘"

`AtomicInteger`는 락 대신 **CAS(Compare-And-Swap)** 라는 CPU 명령어를 쓴다. 원리는 이렇다.

1. 현재 값을 읽는다 (5)
2. "5였으면 6으로 바꿔줘"라고 CPU에 요청한다
3. 그 사이 다른 스레드가 먼저 바꿔서 값이 6이 됐다면? → 요청은 거절당한다
4. 거절당하면 처음부터 다시 시도한다 (재조회 → 재요청)

문지기를 세워 줄을 세우는 대신, 각자 "내가 본 값 기준으로 바꿔도 되냐"고 CPU에 직접 물어보고, 안 되면 다시 물어보는 방식이다. 줄을 서지 않으니 스레드를 재울 필요가 없다 — 이게 **락-프리(Lock-Free)**다.

```java
public void increment() {
    count.incrementAndGet(); // 내부적으로 CAS 재시도 루프
}
```

### AtomicInteger가 경합이 심해지면 오히려 느려지는 이유

CAS가 실패하면 "다시 시도"한다고 했다. 문제는 스레드가 많아질수록(예: 100개) **동시에 같은 값을 보고 동시에 CAS를 시도**하는 빈도가 늘어난다는 것이다. 성공하는 건 매번 딱 1개뿐이고, 나머지는 실패 → 재시도 → 또 실패 → 또 재시도를 반복한다.

이건 마치 창구 하나에 100명이 몰려서 "저요! 저요!" 손을 계속 드는 것과 같다. 아무도 안 쉬지만(Blocking은 없지만) CPU 사이클을 재시도(스핀)에 태워버리는 **Spin Lock 유사 문제**가 생긴다. 경합이 심할수록 처리량이 떨어진다.

### Solution — LongAdder: 아예 줄을 여러 개로 찢는다

`LongAdder`의 아이디어는 단순하다. "다 같은 값 하나를 두고 싸우니까 충돌하는 거 아냐? 그럼 값을 여러 개로 쪼개자."

내부적으로 `Cell[]`이라는 배열을 두고, 스레드마다(정확히는 스레드 해시값에 따라) 서로 다른 셀에 값을 누적시킨다. 은행 창구 하나에 100명을 줄 세우는 대신, **창구를 여러 개 열어서 스레드를 분산**시키는 것과 같다. 합계를 조회할 때만(`sum()`) 모든 셀을 더한다.

```java
public void increment() {
    count.increment(); // 내 스레드에 배정된 Cell에 누적 (충돌 시 다른 Cell로 재배정)
}

public long get() {
    return count.sum(); // 조회 시점에만 모든 Cell을 합산
}
```

세 방식을 100,000번 증가 테스트로 비교하면:

```
[PlainIntCounter]   기대값: 100000 / 실제값:  45133 / 유실: 54867  (동기화 없음 — 틀림)
[AtomicIntCounter]  기대값: 100000 / 실제값: 100000              (CAS — 맞음)
[LongAdderCounter]  기대값: 100000 / 실제값: 100000              (Cell 분산 — 맞음)
```

정합성은 둘 다 완벽하다. 차이는 **경합이 심할 때의 처리량**에서 갈린다.

### 사용 기준

| 상황 | 선택 |
|---|---|
| 값을 자주 "읽어야" 함 (증가시킬 때마다 최신값 필요) | `AtomicInteger` |
| 증가만 자주 하고, 합계 조회는 가끔 (통계, 카운터, 메트릭) | `LongAdder` |
| 경합이 낮은 환경(스레드 수가 적음) | 둘 다 비슷 — `AtomicInteger`가 메모리도 적게 씀 |
| 경합이 매우 심한 환경(스레드 수가 많음) | `LongAdder`가 유리 (Cell 분산으로 CAS 충돌 감소) |

> **면접 답변 포인트**: "AtomicInteger는 CAS로 락 없이 원자성을 보장하지만, 경합이 심하면 CAS 실패로 인한 재시도가 늘어나 성능이 떨어집니다. LongAdder는 내부 값을 여러 Cell로 분산해서 스레드 간 CAS 충돌 자체를 줄이는 대신, 정확한 값을 얻으려면 매번 모든 Cell을 합산해야 해서 '자주 읽는' 용도로는 AtomicInteger보다 불리합니다. 그래서 저는 요청 수 카운팅처럼 '쓰기는 잦고 읽기는 드문' 지표에는 LongAdder를, 즉시 최신값이 필요한 시퀀스 채번 같은 곳엔 AtomicInteger를 씁니다."

---

## 3. HashMap vs ConcurrentHashMap

### Problem — HashMap은 애초에 "혼자 쓰라고" 만들어졌다

`HashMap`은 스레드 안전을 전혀 보장하지 않는다. 이건 버그가 아니라 설계다 — 동기화 비용 없이 최대한 빠르게 동작하도록 만들어졌기 때문에, 여러 스레드가 동시에 손대는 순간부터 문제가 시작된다.

가장 흔한 문제는 카운터와 똑같은 **get-then-put 패턴의 Lost Update**다.

```java
int current = counts.get(key); // Read
counts.put(key, current + 1);  // Write (그 사이 값이 바뀌었어도 무시하고 덮어씀)
```

[UnsafeWordCounter](src/main/java/com/dev/lab/concurrent/UnsafeWordCounter.java)로 같은 키를 100,000번 동시 증가시키면:

```
[UnsafeWordCounter] 기대값: 100000 / 실제값: 28195 / 유실된 카운트: 71805
```

70% 넘게 증발한다. `count++`보다 더 심하게 깨지는 이유는, `get()`과 `put()`이 각각 별도의 메서드 호출이라 그 사이의 "틈"이 원자적 연산인 `count++`보다 더 넓기 때문이다.

더 심각한 문제도 있다. 여러 스레드가 동시에 **새로운 키**를 넣으면 내부 버킷 배열이 리사이즈되는 과정에서 데이터가 꼬이거나, 심한 경우 무한 루프에 빠져 CPU를 100% 잡아먹고 서버가 멈추는 사례도 실제로 보고된 바 있다. "값이 좀 틀리는" 수준을 넘어 "서버가 죽는" 수준까지 갈 수 있다는 뜻이다.

### Solution — ConcurrentHashMap은 "버킷 단위로만" 줄을 세운다

`HashMap` 전체에 락 하나를 거는 건 너무 비싸다(그럼 결국 스레드 하나만 쓰는 것과 다를 게 없다). `ConcurrentHashMap`은 **필요한 부분만** 잠근다.

- 같은 버킷(같은 해시 슬롯)에 있는 키끼리만 충돌이 나므로, 그 버킷의 노드 단위로만 락을 건다 (Java 8 이후 구현 기준: 버킷의 첫 노드에 대해 `synchronized`)
- 서로 다른 키는 대부분 다른 버킷에 떨어지므로, **다른 키를 건드리는 스레드끼리는 서로 기다릴 필요가 없다**
- 값 하나를 원자적으로 갱신하는 `merge()`, `compute()` 같은 메서드를 제공해서 get-then-put 패턴 자체를 없앨 수 있다

```java
public void increment(String key) {
    counts.merge(key, 1, Integer::sum); // 이 키에 대한 read-modify-write가 원자적으로 처리됨
}
```

건물 전체에 경비원 한 명을 세우는 게 아니라, **각 층(버킷)마다 따로 경비원을 세우는 것**과 비슷하다. 같은 층에 볼일 있는 사람끼리만 줄을 서고, 다른 층 사람들은 서로 방해받지 않는다.

```
[SafeWordCounter] 기대값: 100000 / 실제값: 100000
```

한 건도 유실 없이 정확하다.

> **면접 답변 포인트**: "HashMap은 멀티스레드 환경을 전혀 고려하지 않아서, get 후 put처럼 원자적이지 않은 조합을 쓰면 갱신 유실이 생기고, 동시 리사이즈 상황에서는 더 심각한 문제도 발생할 수 있습니다. ConcurrentHashMap은 전체가 아니라 버킷(노드) 단위로 락 범위를 최소화해서 서로 다른 키에 대한 접근은 병렬로 처리되게 하고, merge/compute 같은 원자적 갱신 API를 제공해서 애초에 get-then-put 패턴이 필요 없게 만듭니다. 그래서 Collections.synchronizedMap보다 실질적인 동시 처리량이 훨씬 높습니다."

---

## 4. 메모리 기반 Optimistic Lock (낙관적 락)

### Problem — 락을 오래 쥐고 있는 게 아까운 상황도 있다

지금까지의 락(synchronized, ReentrantLock)은 전부 **비관적 락**이다. "충돌이 날 게 뻔하니 아예 못 들어오게 미리 막자"는 전략이다. 확실하지만, 임계 구역이 길어지면(예: 값을 읽고 → 외부 API 호출하거나 복잡한 계산을 하고 → 다시 쓰는 트랜잭션) 그 시간 내내 다른 스레드를 세워두는 셈이라 손해가 크다.

여기서 실제로 문제가 되는 패턴은 이거다.

```java
long currentBalance = account.getBalance(); // 1. 읽기
// ... 2. 시간이 걸리는 처리 (이 사이에 누가 끼어들 수 있음) ...
account.setBalance(currentBalance + amount); // 3. 읽은 값 기준으로 그대로 덮어쓰기
```

[NaiveAccountService](src/main/java/com/dev/lab/optimistic/NaiveAccountService.java)로, 잔액 1,000원에서 A가 +100원(처리에 300ms), B가 +200원(처리에 50ms)을 "동시에" 시도하게 하면:

```
[NaiveAccountService] 기대값: 1300 / 실제값: 1100 / 유실된 금액: 200
```

B가 먼저 읽고(1,000) 먼저 쓰고(1,200), A는 자기가 읽었던 옛날 값(1,000)에 100을 더한 1,100을 나중에 덮어써버려서 B의 +200원이 통째로 증발한다. `count++`의 Lost Update와 원리는 똑같지만, 이번엔 "처리 시간"이라는 훨씬 큰 틈에서 발생한다는 게 다르다.

### Solution — "내가 읽은 버전이 아직 최신이야?"만 나중에 확인한다

낙관적 락은 이렇게 접근한다: **읽고 계산하는 동안은 아무도 막지 않는다.** 대신 실제로 값을 쓰기 직전, 딱 그 순간에만 "내가 읽었던 버전이랑 지금 버전이 같아?"를 확인한다. 다르면 그 사이 누가 먼저 다녀갔다는 뜻이므로 실패 처리하고 다시 시도한다.

```java
public synchronized void commit(Account account, long amount, int expectedVersion) {
    if (account.getVersion() != expectedVersion) {
        throw new OptimisticLockException(
            "버전 불일치: expected=" + expectedVersion + ", actual=" + account.getVersion());
    }
    account.setBalance(account.getBalance() + amount);
    account.incrementVersion();
}
```

도서관에서 책을 빌리는 상황에 비유하면: 비관적 락은 "내가 다 읽을 때까지 아무도 이 책 못 만지게 서가를 잠가버리는" 방식이고, 낙관적 락은 "일단 아무나 빌려가서 메모하고, 반납할 때 '이 책 내가 빌린 이후로 다른 사람이 안 건드렸나' 딱지(버전)만 확인하는" 방식이다. 충돌이 드물게 일어나는 상황이라면 훨씬 효율적이다.

### 재시도(Retry) 흐름

버전이 틀리면 예외를 던지고 끝나는 게 아니라, **최신 상태를 다시 읽어서 처음부터 다시 시도**하는 것까지가 낙관적 락의 완전한 사이클이다.

```java
public void depositWithRetry(Account account, long amount, long processingDelayMillis) {
    for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
        int expectedVersion = account.getVersion(); // 최신 버전 다시 읽기

        sleep(processingDelayMillis); // 처리 시간

        try {
            commit(account, amount, expectedVersion); // 커밋 시도
            return; // 성공하면 종료
        } catch (OptimisticLockException e) {
            // 충돌 -> 루프 맨 위로 돌아가 최신 버전으로 재시도
        }
    }
    throw new IllegalStateException("최대 재시도 횟수를 초과했습니다.");
}
```

같은 A(+100원, 300ms), B(+200원, 50ms) 시나리오를 [OptimisticAccountService](src/main/java/com/dev/lab/optimistic/OptimisticAccountService.java)로 다시 돌리면:

```
[OptimisticAccountService] 기대값: 1300 / 실제값: 1300 / 최종 버전: 2
```

B가 먼저 커밋해서 버전이 0 → 1이 되고, A는 커밋 직전 버전 체크에서 "내가 읽은 건 버전 0인데 지금은 1이네?"를 감지해 `OptimisticLockException`을 맞는다. 그러면 A는 최신 잔액(1,200)과 최신 버전(1)을 다시 읽어서 재시도하고, 이번엔 충돌 없이 성공한다. 두 입금 모두 살아남아서 최종 잔액이 정확히 1,300원이 되고, 버전은 커밋된 횟수만큼(2) 올라간다.

`읽은_버전과_현재_버전이_다르면_OptimisticLockException이_발생한다` 테스트는 동시성 없이도 이 조건을 바로 재현한다 — 버전을 미리 하나 올려놓고, 옛날 버전으로 `commit()`을 호출하면 예외가 즉시 터진다. 타이밍에 의존하지 않는 결정적(deterministic) 검증이라 가장 신뢰할 수 있는 테스트다.

### 비관적 락 vs 낙관적 락 트레이드오프

| | 비관적 락 (synchronized/ReentrantLock) | 낙관적 락 (version 체크) |
|---|---|---|
| 전략 | 미리 막는다 | 나중에 확인한다 |
| 충돌이 드물 때 | 불필요하게 대기 비용 발생 | 대기 없이 빠름 |
| 충돌이 잦을 때 | 안정적 | 재시도 폭증으로 오히려 손해 |
| 실패 처리 | 자동으로 순서가 보장됨 | 호출부가 재시도 로직을 직접 구현해야 함 |
| 대표 사용처 | 짧고 확실한 임계 구역 (카운터 증가 등) | 긴 트랜잭션, 충돌이 드문 도메인 (게시글 수정, 재고 확인 등) |

> **면접 답변 포인트**: "낙관적 락은 락을 아예 걸지 않고, 커밋 시점에 읽었던 버전과 현재 버전을 비교해서 충돌을 감지합니다. 읽기~처리 구간은 아무도 대기시키지 않아서 처리 시간이 긴 트랜잭션이나 충돌이 드문 상황에서 유리합니다. 대신 충돌이 잦은 환경에서는 재시도가 계속 실패하며 오히려 낭비가 커질 수 있어서, 재시도 횟수 상한을 두거나 충돌 빈도가 높으면 비관적 락으로 전환하는 게 낫습니다. JPA의 `@Version` 기반 낙관적 락도 정확히 같은 원리로, 커밋(UPDATE) 시점에 WHERE 절에 버전을 같이 걸어서 영향받은 row가 0건이면 OptimisticLockException을 던지는 방식입니다."

---

## 5. 벤치마크 함정 — 무엇을, 언제부터 언제까지 잴 것인가

지금까지는 "정합성"(값이 맞냐 틀리냐)만 봤다. 이번 절은 "속도"를 잴 때 흔히 걸려 넘어지는 두 가지 함정을 다룬다. [practice-guide](practice-guide/day1-concurrency-reverse-engineering.md) 실습으로 `CounterConcurrencyTest`, `ReentrantLockTest`, `AtomicCounterTest`에 소요시간 측정을 직접 추가해보면서 실제로 걸려본 함정들이다.

### Problem 1 — 측정 구간에 "재려는 대상과 무관한 비용"이 섞여 들어간다

세 카운터를 각각 측정해보면 이런 결과가 나온다.

```
[SynchronizedCounter]    100000/100000, 21ms
[ReentrantLockCounter]   100000/100000, 12ms
[AtomicIntCounter]       100000/100000,  4ms
```

숫자만 보면 "AtomicInteger가 synchronized보다 5배 빠르다"고 결론 내리기 쉽다. 그런데 실제 코드를 보면:

```java
long start = System.nanoTime();

runConcurrently(THREAD_COUNT, () -> { ... });   // ← 스레드풀 생성 + 100개 스레드 제출 + 준비 대기까지 전부 포함

long elapsed = System.nanoTime() - start;
```

`runConcurrently()` **호출 전체**를 감쌌기 때문에, 이 시간에는 "락 자체의 비용"뿐 아니라 "스레드 풀을 새로 만들고 100개 스레드를 제출한 뒤 전부 준비될 때까지 기다리는 고정 비용"까지 섞여 있다. 이 고정 비용은 락의 종류와 무관하게 매번 들쭉날쭉하므로, 다시 실행하면 순서가 뒤집힐 수도 있다.

재려는 대상이 "동시 실행 구간의 락 비용"이라면, 측정 구간도 딱 거기까지여야 한다.

```java
readyLatch.await();          // 여기까지는 준비 단계 — 측정에서 제외
long start = System.nanoTime();
startLatch.countDown();      // 모든 스레드 동시 출발
doneLatch.await();           // 모든 스레드 완료
long elapsed = System.nanoTime() - start;  // 이 구간만 "실제로 일한 시간"
```

비유하면, 육상 100m 경기 기록을 잴 때 "선수들이 트랙에 줄 서는 시간"까지 스톱워치에 넣고 재는 것과 같다. 출발 신호(`startLatch.countDown()`)가 울린 순간부터 결승선(`doneLatch.await()`)까지만 재야 그 경기의 진짜 기록이다.

### Before → After — 실제로 고쳐서 비교해본 결과

[CounterConcurrencyTest](src/test/java/com/dev/lab/lock/CounterConcurrencyTest.java)와 [ReentrantLockTest](src/test/java/com/dev/lab/lock/ReentrantLockTest.java)에 처음 소요시간 측정을 추가했을 때는 정확히 이 함정에 걸렸었다.

**Before — 호출부에서 `runConcurrently()` 전체를 감싸는 방식**

```java
long start = System.nanoTime();

runConcurrently(THREAD_COUNT, () -> {
    for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
        counter.increment();
    }
});

long elapsed = System.nanoTime() - start;
long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(elapsed);
```

이 `runConcurrently()` 내부를 뜯어보면 왜 문제인지 더 명확해진다.

```java
private void runConcurrently(int threadCount, Runnable task) throws InterruptedException {
    ExecutorService executorService = Executors.newFixedThreadPool(threadCount);  // ① 스레드풀 생성
    CountDownLatch readyLatch = new CountDownLatch(threadCount);
    CountDownLatch startLatch = new CountDownLatch(1);
    CountDownLatch doneLatch = new CountDownLatch(threadCount);

    for (int i = 0; i < threadCount; i++) {
        executorService.submit(...);   // ② 100개 스레드 제출
    }

    readyLatch.await();      // ③ 100개 스레드가 전부 "준비 완료" 상태가 될 때까지 대기
    startLatch.countDown();  // ④ 여기서부터가 진짜 "동시 실행" 시작
    doneLatch.await();       // ⑤ 여기서 끝 — 진짜 측정하려는 구간은 ④~⑤뿐
    executorService.shutdown();
}
```

Before 방식은 `start`를 ①보다도 먼저 찍기 때문에, ①(스레드풀 생성)·②(100개 스레드 제출)·③(준비 대기)까지 전부 "락의 소요 시간"에 섞여 들어간다. 락의 종류와는 무관한, 매번 들쭉날쭉한 고정비용이다.

**After — 측정 자체를 `runConcurrently()` 안으로 옮기고 반환값으로 받는 방식**

```java
private long runConcurrently(int threadCount, Runnable task) throws InterruptedException {
    ExecutorService executorService = Executors.newFixedThreadPool(threadCount);
    CountDownLatch readyLatch = new CountDownLatch(threadCount);
    CountDownLatch startLatch = new CountDownLatch(1);
    CountDownLatch doneLatch = new CountDownLatch(threadCount);

    for (int i = 0; i < threadCount; i++) {
        executorService.submit(() -> {
            readyLatch.countDown();
            try {
                startLatch.await();
                task.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                doneLatch.countDown();
            }
        });
    }

    readyLatch.await();

    long start = System.nanoTime();     // ← ③ 다음, 준비가 끝난 직후부터
    startLatch.countDown();
    doneLatch.await();
    long elapsed = System.nanoTime() - start;  // ← ⑤ 직후까지만

    executorService.shutdown();
    return elapsed;
}
```

호출부는 `runConcurrently()`가 돌려주는 값을 그대로 쓰면 되니 오히려 더 단순해진다.

```java
long elapsed = runConcurrently(THREAD_COUNT, () -> {
    for (int i = 0; i < INCREMENTS_PER_THREAD; i++) {
        counter.increment();
    }
});

System.out.println("... / 소요 시간: " + TimeUnit.NANOSECONDS.toMillis(elapsed) + "ms");
```

**실제 수치 변화**

같은 테스트를 Before/After 방식으로 각각 돌려서 나온 결과다.

| 구현체 | Before (준비 비용 포함) | After (동시 실행 구간만) |
|---|---|---|
| `SynchronizedCounter` | 21ms | 12ms |
| `ReentrantLockCounter` | 12ms | 5ms |
| `AtomicIntCounter` | 4ms | 4ms |

측정 구간을 바로잡고 나니 `ReentrantLockCounter`(5ms)가 `SynchronizedCounter`(12ms)보다 확연히 빨라졌고, `AtomicIntCounter`(4ms)와의 격차도 크게 줄었다. Before 수치로 봤을 때의 "ReentrantLock이 synchronized보다 조금 빠른 정도"라는 인상 자체가, 상당 부분 준비 비용이라는 노이즈 때문이었다는 뜻이다. **측정 구간을 어떻게 잡느냐가 결론 자체를 바꿀 수 있다**는 걸 숫자로 확인한 셈이다.

### Problem 2 — JIT 워밍업이 첫 실행을 왜곡한다

같은 실습에서 `AtomicIntCounter`(4ms)보다 `LongAdderCounter`(20ms)가 5배 느리게 나온 적이 있다. `CONCURRENCY_LAB_NOTES.md` 2절에서 다뤘듯 이론상으로는 LongAdder가 밀릴 이유가 없는데도 이런 역전이 나온 이유는, 이 테스트 클래스 안에서 실행 순서가 `PlainIntCounter → LongAdderCounter → AtomicIntCounter`였기 때문이다.

JVM은 시작할 때 모든 코드를 인터프리터로 한 줄씩 실행하다가, 같은 코드 경로가 충분히 여러 번 반복돼야 JIT 컴파일러가 그 부분을 최적화된 기계어로 바꿔치기한다(**JIT 워밍업**). `LongAdderCounter`는 내부적으로 `Cell[]` 배열을 처음 쓸 때 지연 초기화하는데, 이 테스트에서 처음(정확히는 두 번째)으로 실행되는 바람에 "아직 최적화가 덜 된 상태 + 배열 초기화 비용"이 고스란히 측정값에 얹혔을 가능성이 크다.

즉 **단 한 번의 실행 결과, 특히 테스트 스위트에서 먼저 실행된 케이스의 숫자는 그 자체로 신뢰하기 어렵다.** 제대로 비교하려면 같은 코드를 여러 번(워밍업 라운드) 실행해서 워밍업을 태운 뒤, 그다음 실행들의 평균/중앙값을 봐야 한다. 이런 문제를 정면으로 다루는 도구가 JMH(Java Microbenchmark Harness)이고, 지금처럼 JUnit 테스트 안에서 `System.nanoTime()`으로 재는 방식은 "정합성 검증하는 김에 대략적인 감을 잡는" 용도로만 신뢰하는 게 맞다.

### 정리 — 벤치마크를 볼 때 항상 확인할 것

| 확인할 것 | 왜 |
|---|---|
| 측정 시작/끝 지점이 재려는 대상과 정확히 일치하는가 | 준비/정리 비용이 섞이면 비교 대상과 무관한 오차가 생긴다 |
| 같은 프로세스에서 몇 번째로 실행된 코드인가 | 먼저 실행될수록 JIT 워밍업이 덜 된 상태라 불리하게 측정된다 |
| 한 번만 재고 결론 내리진 않았는가 | 단발성 측정은 노이즈(스레드 스케줄링, GC 등)에 취약하다 |

> **면접 답변 포인트**: "성능 비교 코드를 짤 때 가장 흔한 실수가 측정 구간에 준비 비용을 포함시키는 겁니다. 예를 들어 스레드 풀 생성이나 스레드가 준비될 때까지 기다리는 시간까지 스톱워치에 넣으면, 정작 비교하려던 로직(락 vs CAS)의 차이가 그 노이즈에 묻혀버립니다. 또 JVM은 JIT 워밍업이 있어서 같은 테스트 안에서 먼저 실행된 코드가 불리하게 측정될 수 있습니다. 그래서 저는 정합성 테스트에 곁들이는 수준의 시간 측정은 참고용으로만 쓰고, 실제 성능 비교가 중요한 의사결정이라면 JMH처럼 워밍업 라운드를 분리해주는 도구를 씁니다."

---

## 한 장 요약

| 기법 | 핵심 아이디어 | 이 랩에서 확인한 것 |
|---|---|---|
| synchronized / ReentrantLock | 임계 구역에 한 명만 들어오게 줄을 세운다 | 락 없이 100,000번 증가 시 최대 55% 유실, 락 적용 시 100% 정확 |
| ReentrantLock.tryLock(timeout) | 무한 대기 대신 정해진 시간만 기다리고 포기한다 | 100ms 타임아웃이 정확히 101ms에 실패 반환 |
| AtomicInteger | CAS로 락 없이 원자적 갱신, 실패 시 재시도 | 정확도는 100%, 경합 심하면 재시도 비용 증가 |
| LongAdder | 값을 여러 Cell로 쪼개 CAS 충돌 자체를 줄임 | 정확도는 100%, 쓰기 위주 고경합 환경에 유리 |
| ConcurrentHashMap | 버킷 단위로만 락을 걸어 서로 다른 키는 병렬 처리 | HashMap은 71% 유실, merge() 적용 시 100% 정확 |
| Optimistic Lock (version) | 미리 막지 않고, 커밋 시점에 버전만 확인 | 버전 불일치 시 예외, 재시도로 최종 정합성 100% 회복 |
| 벤치마크 함정 | 측정 구간과 JIT 워밍업을 통제하지 않으면 숫자가 결론을 왜곡한다 | 준비 비용 포함 여부로 순위가 바뀌고, 워밍업 안 된 LongAdder가 AtomicInteger보다 느리게 측정됨 |

이 문서는 [CLAUDE.md](CLAUDE.md)의 1단계(동시성/락) 실습 결과를 정리한 것이며, 실제 코드와 테스트는 `com.dev.lab.lock`, `com.dev.lab.concurrent`, `com.dev.lab.optimistic` 패키지에 있다.
