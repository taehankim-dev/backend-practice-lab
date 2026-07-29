# Day 1 실습 가이드 — 동시성 락 역공학 (2026-07-29)

`com.dev.lab.concurrent`, `com.dev.lab.lock`에 이미 있는 "정답 코드"를 일부러 지우고, 힌트만 보면서 직접 다시 타이핑해 내 것으로 만드는 실습이다. 정답을 보고 베끼는 순간 손맛도 학습 효과도 사라지니, **막힌 순간부터가 진짜 공부**라고 생각하고 진행하자.

## 진행 규칙

1. 각 STEP은 순서대로 진행한다 — STEP 1에서 실패를 직접 눈으로 봐야 STEP 2의 복구가 의미 있다.
2. STEP 2에서 막히면 아래 "힌트 단계"를 하나씩만 열어본다. 한 번에 다 보지 말 것.
3. 테스트 결과(터미널 출력, 특히 실패 메시지)는 그대로 대화방에 붙여넣는다 — 그 결과를 보고 Race Condition/CAS/Context Switching 관점에서 함께 짚어본다. 여기서는 "무엇을 관찰해야 하는지"만 안내하고, "왜 그런지"에 대한 해설은 네가 결과를 가져온 다음에 진행한다.

## STEP 0. 시작 전 안전장치 + 기준선 확인

지금부터 정상 동작하는 코드를 일부러 망가뜨릴 거라, 실습용 브랜치를 하나 파두면 마음 편하게 지우고 되돌릴 수 있다.

```bash
git checkout -b practice/day1-concurrency
```

그다음, 지금 상태가 전부 초록불인지 먼저 확인한다. 이게 기준선(baseline)이다.

```bash
gradlew.bat test --tests "com.dev.lab.concurrent.*" --tests "com.dev.lab.lock.*"
```

`BUILD SUCCESSFUL`이 떠야 STEP 1을 시작할 수 있다. 여기서부터 이미 빨간불이면, 먼저 그 결과를 대화방에 가져와줘.

---

## STEP 1. 고장 내기 — Race Condition을 직접 눈으로 보기

아래 두 미션 중 **하나를 골라서** (시간이 되면 둘 다) 진행한다.

### 미션 A. `AtomicIntCounter` 고장 내기

**대상 파일**: [src/main/java/com/dev/lab/concurrent/AtomicIntCounter.java](../src/main/java/com/dev/lab/concurrent/AtomicIntCounter.java)

1. `AtomicInteger count` 필드를 지우고, 평범한 `int count = 0;`으로 바꾼다.
2. `increment()` 안의 `count.incrementAndGet();`을 `count++;`로 바꾼다.
3. `get()`(또는 값을 반환하는 메서드) 안의 `count.get()`을 그냥 `count`로 바꾼다.
4. import 문에서 더 이상 안 쓰는 `AtomicInteger`도 지운다.

즉, `AtomicIntCounter`를 껍데기만 그대로 두고 속은 [PlainIntCounter](../src/main/java/com/dev/lab/concurrent/PlainIntCounter.java)처럼 만드는 것이다.

### 미션 B. `ReentrantLockCounter` 고장 내기

**대상 파일**: [src/main/java/com/dev/lab/lock/ReentrantLockCounter.java](../src/main/java/com/dev/lab/lock/ReentrantLockCounter.java)

1. `private final Lock lock = new ReentrantLock();` 필드를 지운다.
2. `increment()`의 `lock.lock(); try { count++; } finally { lock.unlock(); }`을 그냥 `count++;` 한 줄로 바꾼다.
3. `getCount()`도 `lock.lock()/unlock()` 없이 그냥 `return count;`로 바꾼다.
4. 이제 안 쓰는 `Lock`, `ReentrantLock` import도 지운다.

### 고장난 상태로 테스트 실행

미션 A를 했다면:

```bash
gradlew.bat test --tests "com.dev.lab.concurrent.AtomicCounterTest"
```

미션 B를 했다면:

```bash
gradlew.bat test --tests "com.dev.lab.lock.ReentrantLockTest"
```

### 관찰 포인트 (기록해두면 좋음)

- [ ] `BUILD FAILED`가 떴는가?
- [ ] 실패 메시지에 나온 "실제 값"이 기대값(`100000`)보다 작은가, 얼마나 작은가?
- [ ] **같은 명령을 3번 연속 실행**해본다 — 실패할 때마다 "실제 값"이 매번 다른가? 어떤 회차는 우연히 통과하기도 하는가?
- [ ] 콘솔에 있는 `[AtomicIntCounter] 기대값: ... / 실제값: ...` (또는 `[ReentrantLockCounter] ...`) 로그를 캡처해둔다.

세 번째 관찰 포인트가 이번 STEP의 핵심이다. 코드에 "버그"가 있는 게 아니라, **타이밍에 따라 결과가 매번 달라진다**는 점을 직접 느껴보는 게 목적이다. 결과를 가져오면 이게 왜 매번 다른지, 어느 지점에서 값이 유실되는지 같이 짚어보자.

---

## STEP 2. 직접 복구하기 — 힌트만 보고 초록불 만들기

이제 STEP 1에서 지운 걸 원래대로 되돌릴 차례다. 단, 기억에 의존해서 직접 타이핑하고, 막히면 아래 힌트를 **1단계부터 순서대로** 열어본다.

### 미션 A 복구 — `AtomicIntCounter`

빈칸을 채운다는 느낌으로 접근해보자.

```java
package com.dev.lab.concurrent;

// TODO: 이 클래스가 필요하다 — java.util.concurrent.atomic 패키지 아래 있음

public class AtomicIntCounter {

    // TODO: int를 감싸서 "읽고 -> 1 더하고 -> 쓰는" 걸 한 번의 원자적 연산으로 만들어주는 타입은?
    private final /* ??? */ count = /* 초기값 0으로 생성 */;

    public void increment() {
        // TODO: count를 원자적으로 1 증가시키는 메서드 이름은? (increment + AndGet 조합을 떠올려보자)
    }

    public int get() {
        // TODO: 현재 값을 꺼내는 메서드는?
    }
}
```

<details>
<summary>힌트 1 (개념만)</summary>

`java.util.concurrent.atomic` 패키지에는 `int` 하나를 락 없이 원자적으로 다루게 해주는 래퍼 클래스가 있다. 이름 자체에 "무엇을 감싸는지"가 들어 있다.

</details>

<details>
<summary>힌트 2 (타입 이름 공개)</summary>

타입 이름: `AtomicInteger`. 생성자에 초깃값을 넣을 수 있다 (`new AtomicInteger(0)`).

증가시키는 메서드는 "증가시키고(increment) 그 다음 값을 반환한다(AndGet)"는 뜻의 이름이다. 값을 꺼내는 메서드는 아주 단순한 getter 이름 하나다.

</details>

<details>
<summary>힌트 3 (거의 다 — 메서드 시그니처까지)</summary>

- 필드 선언: `private final AtomicInteger count = new AtomicInteger(0);`
- 증가: `count.____AndGet();` — 빈칸에 들어갈 동사 하나만 채우면 된다.
- 조회: `count.____();` — get 계열 메서드 하나.

</details>

### 미션 B 복구 — `ReentrantLockCounter`

```java
package com.dev.lab.lock;

// TODO: Lock 인터페이스와 그 구현체가 필요하다 — java.util.concurrent.locks 패키지

public class ReentrantLockCounter {

    private int count = 0;
    private final /* ??? */ lock = new /* ??? */();

    public void increment() {
        // TODO: 락을 잡는다
        try {
            count++;
        } finally {
            // TODO: 예외가 나든 안 나든 반드시 락을 놓아줘야 한다 — 어떤 블록을 써야 이게 보장될까? (이미 위에 있음, 여기 채울 건 락 해제 코드)
        }
    }

    public int getCount() {
        // TODO: increment()와 똑같은 락 획득/해제 패턴을 여기도 적용
        try {
            return count;
        } finally {
            // TODO
        }
    }
}
```

<details>
<summary>힌트 1 (개념만)</summary>

`synchronized`처럼 상호 배제를 보장하지만, 락을 거는 시점과 푸는 시점을 코드로 직접 제어할 수 있는 타입이 `java.util.concurrent.locks` 패키지에 있다. 인터페이스 하나와 그 구현체 하나, 두 개의 이름을 import해야 한다.

</details>

<details>
<summary>힌트 2 (타입 이름 공개)</summary>

인터페이스: `Lock`. 구현체: `ReentrantLock`. `synchronized`와 달리 `{ }` 블록이 자동으로 락을 풀어주지 않기 때문에, 락을 거는 메서드와 푸는 메서드를 직접 짝지어 호출해야 한다.

</details>

<details>
<summary>힌트 3 (거의 다 — 메서드 이름까지)</summary>

- 필드: `private final Lock lock = new ReentrantLock();`
- 락 걸기: `lock.____();` (동사 하나)
- 락 풀기: `lock.____();` (락 걸기와 반대 동작을 뜻하는 동사)
- 락 풀기는 반드시 `try` 블록이 끝난 뒤 **예외가 나도 실행되는** 자리에 있어야 한다 — 그 자리가 어디였는지 기억해보자.

</details>

### 다시 초록불 확인

```bash
gradlew.bat test --tests "com.dev.lab.concurrent.*" --tests "com.dev.lab.lock.*"
```

`BUILD SUCCESSFUL`이 뜨면 성공이다. 몇 번 더 반복 실행해서 매번 통과하는지도 확인해보자 (STEP 1에서는 매번 다른 값이 나왔지만, 이제는 몇 번을 돌려도 항상 정확한 값이 나와야 한다).

---

## STEP 3. 성능 비교하기 — 락 vs 락-프리, 얼마나 차이 날까

정합성은 둘 다 100% 맞는데, **속도**는 다르다. 이걸 눈으로 확인하는 미션이다.

### 3-1. 이미 있는 비교 결과 먼저 읽어보기

[AtomicCounterTest](../src/test/java/com/dev/lab/concurrent/AtomicCounterTest.java)는 이미 `PlainIntCounter` / `AtomicIntCounter` / `LongAdderCounter` 각각의 소요 시간(`elapsedNanos` → `toMillis()`)을 콘솔에 찍고 있다. 먼저 이 파일을 열어서 시간을 어떻게 재고 있는지 읽어보자 — `runConcurrently()`가 `long`을 반환하도록 되어 있고, `startLatch.countDown()` 직후부터 `doneLatch.await()` 직후까지만 시간을 잰다는 걸 확인한다 (스레드 준비 시간은 재지 않는다는 점이 중요하다 — 왜 그런지 생각해보자).

```bash
gradlew.bat test --tests "com.dev.lab.concurrent.AtomicCounterTest" -i
```

콘솔에서 아래 세 줄을 찾아 소요시간을 비교한다.

```
[PlainIntCounter]   ... / 소요시간: ???ms
[AtomicIntCounter]  ... / 소요시간: ???ms
[LongAdderCounter]  ... / 소요시간: ???ms
```

### 3-2. 미션 — `CounterConcurrencyTest`에 소요시간 측정 직접 추가하기

[CounterConcurrencyTest](../src/test/java/com/dev/lab/lock/CounterConcurrencyTest.java)(`UnsafeCounter` vs `SynchronizedCounter`)와 [ReentrantLockTest](../src/test/java/com/dev/lab/lock/ReentrantLockTest.java)(`ReentrantLockCounter`)에는 아직 소요시간 측정이 없다. `AtomicCounterTest`가 시간을 재는 방식을 참고해서 (그대로 복붙하지 말고, 구조만 참고해서) 아래를 직접 해본다.

- [ ] `CounterConcurrencyTest.runConcurrently()`가 `void` 대신 소요시간(`long`, 밀리초든 나노초든)을 반환하도록 바꾼다.
- [ ] 두 테스트 메서드(`락_미적용_시...`, `synchronized_적용_시...`) 각각에서 반환된 소요시간을 `System.out.println`으로 출력한다.
- [ ] `ReentrantLockTest`의 `ReentrantLock_적용_시_카운트가_항상_정확하다()` 테스트에도 같은 방식으로 소요시간 출력을 추가한다.

다 되면 네 가지 구현체를 한 번에 비교해서 실행해본다.

```bash
gradlew.bat test --tests "com.dev.lab.lock.CounterConcurrencyTest" --tests "com.dev.lab.lock.ReentrantLockTest" --tests "com.dev.lab.concurrent.AtomicCounterTest" -i
```

`SynchronizedCounter`, `ReentrantLockCounter`, `AtomicIntCounter`, `LongAdderCounter` 네 개의 소요시간을 나란히 정리해서 대화방에 붙여넣어줘 — 어떤 게 가장 빠르고 느린지, 그 순서가 왜 그렇게 나왔을지 함께 분석해보자.

### 소요시간을 "표현"하는 방법 — 막히면 여기부터

시간을 재는 것과, 잰 시간을 사람이 읽을 수 있게 출력하는 건 별개 문제다. 아래 세 가지를 순서대로 고민해보자.

<details>
<summary>힌트 1 (언제부터 언제까지 재야 할까)</summary>

스레드 풀을 만들고 스레드들이 `readyLatch`로 준비되길 기다리는 시간까지 재버리면 안 된다 — 그건 "동시성 처리 자체의 비용"이 아니라 "스레드 준비 비용"이라 매번 들쭉날쭉하다.

재야 하는 구간은 정확히 이거다: **모든 스레드가 동시에 출발하는 신호(`startLatch.countDown()`)를 보낸 직후부터, 모든 스레드가 끝났다는 신호(`doneLatch.await()`가 리턴)를 받은 직후까지.**

시간을 재는 두 시점 사이에 어떤 코드가 있었는지 `runConcurrently()` 안을 다시 들여다보자.

</details>

<details>
<summary>힌트 2 (무엇으로 재야 할까 — currentTimeMillis vs nanoTime)</summary>

시간 간격(duration)을 잴 때는 `System.currentTimeMillis()`보다 `System.nanoTime()`이 더 적합하다. 시스템 시계가 NTP 동기화 등으로 살짝 튈 수 있는 `currentTimeMillis()`와 달리, `nanoTime()`은 "흐른 시간"만 재는 데 특화되어 있고 오차가 없다.

```java
long start = System.nanoTime();
// ... 여기서 뭔가 실행 ...
long elapsed = System.nanoTime() - start; // 단위: 나노초
```

`AtomicCounterTest.runConcurrently()`가 정확히 이 패턴으로 `long`을 반환하고 있다 — 이번엔 참고만 하고 `CounterConcurrencyTest`/`ReentrantLockTest`에는 직접 타이핑해서 옮겨보자.

</details>

<details>
<summary>힌트 3 (나노초를 밀리초로 바꿔서 출력하기)</summary>

`nanoTime()`의 차이값은 나노초 단위라 `1234567890` 같은 숫자가 나와서 눈으로 읽기 힘들다. 밀리초로 바꿔주는 변환 메서드가 `java.util.concurrent.TimeUnit`에 있다.

```java
import java.util.concurrent.TimeUnit;

long elapsedNanos = runConcurrently(...);
long elapsedMillis = TimeUnit.NANOSECONDS.to____(elapsedNanos); // 빈칸에 들어갈 단위는?

System.out.println("[SynchronizedCounter] ... / 소요시간: " + elapsedMillis + "ms");
```

`AtomicCounterTest`의 `toMillis(long nanos)` private 메서드가 정확히 이 변환을 하고 있다 — 똑같이 헬퍼 메서드로 뽑아내도 되고, 인라인으로 한 줄에 써도 된다. (참고: 나노초를 1,000,000으로 직접 나눠도 결과는 같지만, `TimeUnit`을 쓰면 "무슨 단위로 변환하는지"가 코드에 이름으로 드러나서 더 읽기 좋다.)

</details>

### 3-3. 추가로 해보면 좋은 것 (선택)

- 각 테스트 상단의 `THREAD_COUNT`를 `100` → `10`으로 낮춰서 다시 돌려본다. 락 기반과 락-프리 기반의 소요시간 차이가 스레드 수가 적을 때도 여전히 크게 나는지 확인해본다.
- 반대로 `THREAD_COUNT`를 늘려본다 (예: `500`). `AtomicIntCounter`와 `LongAdderCounter`의 격차가 스레드 수에 따라 어떻게 변하는지 관찰해본다.
- ⚠️ `THREAD_COUNT`를 너무 크게 올리면 스레드 풀 생성 자체가 느려지거나 테스트가 오래 걸릴 수 있다. 무리하지 않는 선에서 단계적으로 올려보자.

---

## 다 끝났다면

1. `git status`, `git diff`로 최종적으로 뭐가 바뀌었는지 한 번 훑어본다 (원래 코드와 거의 똑같아졌는지 셀프 체크).
2. 실습용 브랜치는 그대로 둬도 되고, 지우고 싶으면 `main`으로 돌아가서 `git branch -D practice/day1-concurrency`로 지워도 된다 — 정답 코드는 이미 `main`에 그대로 남아있다.
3. STEP별로 관찰한 결과(특히 STEP 1의 매번 다른 실패값, STEP 3의 소요시간 비교표)를 대화방에 가져오면, [CONCURRENCY_LAB_NOTES.md](../CONCURRENCY_LAB_NOTES.md)에서 다룬 개념들(Read-Modify-Write, CAS, Context Switching)과 연결해서 하나씩 짚어준다.
