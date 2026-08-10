# Redis 핵심 기술 및 분산 락 실습 노트 (REDIS_LAB_NOTES)

이 문서는 `backend-practice-lab`의 `com.dev.lab.redis` 패키지에서 직접 구현하고 검증한 Redis 분산 락, 캐싱 개념을 정리한 것이다. 앞서 정리한 [CONCURRENCY_LAB_NOTES.md](CONCURRENCY_LAB_NOTES.md)가 "한 JVM 안에서" 스레드끼리 싸우는 문제를 다뤘다면, 이 문서는 "여러 서버가 동시에" 하나의 자원을 두고 싸우는 문제를 다룬다. 문제 상황 → 해결 원리 → 면접 단골 질문 순서로 정리했다.

---

## 1. 왜 Redis 분산 락(Distributed Lock)이 필요한가?

### Problem — synchronized는 "이 JVM 안에서만" 유효하다

[CounterConcurrencyTest](src/test/java/com/dev/lab/lock/CounterConcurrencyTest.java), [ReentrantLockTest](src/test/java/com/dev/lab/lock/ReentrantLockTest.java)에서 검증했듯, `synchronized`와 `ReentrantLock`은 같은 프로세스(JVM) 안의 스레드끼리는 완벽하게 줄을 세운다. 문제는 전제 조건이다 — **"같은 프로세스 안"**이라는 조건.

서비스가 잘돼서 서버를 2대, 3대로 스케일 아웃했다고 해보자. 재고 100개짜리 상품에 대해 "재고 확인 → 차감" 로직을 각 서버가 `synchronized`로 아무리 꼼꼼히 감싸도 소용없다.

- 서버 A의 스레드와 서버 B의 스레드는 **서로 다른 JVM**에 살고 있다
- `synchronized`가 지키는 락은 그 JVM의 메모리 안에만 존재하는 객체다
- 서버 A가 자기 프로세스 안에서 아무리 완벽하게 줄을 세워도, 서버 B는 그 줄을 볼 수조차 없다

비유하자면, 같은 건물(서버 A) 안에서는 문지기가 완벽하게 줄을 세우는데, 옆 건물(서버 B)에도 같은 창고로 들어가는 문이 따로 있어서 그 문으로는 아무나 드나드는 상황이다. 창고(재고 데이터)는 하나인데 문지기는 건물마다 따로 서 있으니 의미가 없다.

### Solution — 모두가 볼 수 있는 곳에 락을 둔다

해법은 단순하다: **락 자체를 각 서버의 메모리가 아니라, 모든 서버가 공통으로 접근할 수 있는 외부 저장소에 둔다.** 이게 분산 락(Distributed Lock)이다. Redis, ZooKeeper, DB 등이 이 "모두가 보는 창고 열쇠 보관함" 역할을 할 수 있는데, Redis는 인메모리라 응답 속도가 빠르고 `SET key value NX EX`처럼 락 구현에 딱 맞는 원자적 명령어를 기본 제공해서 가장 널리 쓰인다.

```
서버 A ─┐
서버 B ─┼─→  Redis (공용 락 저장소)  →  "지금 락은 서버 A가 쥐고 있음"
서버 C ─┘
```

이 랩의 [StockService](src/main/java/com/dev/lab/redis/lock/StockService.java)/[RedissonLockStockService](src/main/java/com/dev/lab/redis/lock/RedissonLockStockService.java)는 여러 서버를 흉내내기 위해 재고 값 자체를 JVM 필드가 아니라 **Redis 문자열 키**(`lab:stock`)에 저장한다. 여러 스레드(=여러 서버 인스턴스라고 가정)가 이 하나의 Redis 값을 두고 경쟁하게 만들고, 그 경쟁을 Redis 위의 락으로 조정하는 것이다.

> **면접 답변 포인트**: "단일 서버에서는 JVM 락으로 충분하지만, 스케일 아웃한 순간 각 인스턴스가 서로 다른 메모리 공간을 갖기 때문에 JVM 락은 무력화됩니다. 그래서 모든 인스턴스가 공유하는 외부 저장소(Redis 등)에 '지금 누가 락을 쥐고 있는지'를 기록하고, 그 기록을 원자적으로 갱신하는 방식으로 분산 락을 구현합니다."

---

## 2. Redisson vs Lettuce (분산 락 구현 방식 비교)

Redis로 분산 락을 만드는 방법 자체는 라이브러리마다 크게 다르지 않다 — 결국 `SET key value NX PX ttl` 같은 원자적 명령 하나로 "내가 먼저 락을 잡았다"를 표현한다. 진짜 차이는 **"락을 못 잡았을 때 어떻게 기다리느냐"**에서 갈린다.

### Lettuce 방식 — 스핀 락(Spin Lock)

Spring Data Redis의 기본 클라이언트인 Lettuce는 락 자체를 위한 별도 기능이 없다. 직접 구현한다면 보통 이렇게 짠다.

```java
while (!redisTemplate.opsForValue().setIfAbsent(lockKey, "locked", ttl)) {
    // 락을 못 잡으면 계속 재시도
}
```

이건 [AtomicInteger의 CAS 재시도](CONCURRENCY_LAB_NOTES.md#2-atomicinteger-vs-longadder-락-프리-원자적-연산)와 똑같은 문제를 겪는다. 락을 기다리는 스레드가 "잡았나? 안 잡았나? 잡았나?"를 **쉬지 않고 Redis에 물어본다.** 대기자가 10명이면 Redis는 초당 수백~수천 번의 `SETNX` 요청을 그냥 "안 됨" 응답을 돌려주기 위해 처리해야 한다. 락을 오래 기다릴수록, 대기자가 많을수록 Redis 서버에 불필요한 부하가 계속 쌓인다.

### Redisson 방식 — Pub/Sub 기반 대기

Redisson은 다르게 접근한다. 락을 못 잡은 스레드는 무작정 물어보는 대신, **"락이 풀리면 알려줘"**라고 Redis의 Pub/Sub 채널을 구독해 놓고 조용히 기다린다.

1. 스레드 A가 락 획득에 실패한다
2. A는 해당 락 전용 채널(예: `redisson_lock__channel:{lockKey}`)을 구독하고 대기 상태로 들어간다 (폴링 없음)
3. 락을 쥐고 있던 스레드 B가 작업을 마치고 `unlock()`을 호출한다
4. Redisson은 unlock 시점에 그 채널로 "락 풀렸다" 메시지를 publish한다
5. 구독 중이던 A가 메시지를 받고 그제서야 다시 락 획득을 시도한다

은행 창구에 비유하면, Lettuce 방식은 번호표 없이 "저요! 저요!" 계속 손을 드는 것이고, Redisson 방식은 번호표를 뽑고 자리에 앉아 있다가 "다음 고객님" 안내 방송이 나올 때만 움직이는 것이다. 같은 결과를 얻지만 창구(Redis) 입장에서 처리해야 할 불필요한 질문의 양이 비교가 안 된다.

이 랩의 [RedissonLockStockService](src/main/java/com/dev/lab/redis/lock/RedissonLockStockService.java)가 `redissonClient.getLock(LOCK_KEY)`로 얻는 `RLock`이 바로 이 Pub/Sub 대기 방식을 내장하고 있다.

### Lease Time과 Watchdog — "락을 얼마나 오래 쥐고 있게 둘 것인가"

락을 잡은 서버가 응답 없이 죽어버리면 어떻게 될까? unlock이 영원히 호출되지 않으니, 락은 **영원히 잠긴 채로 남는다.** 아무도 그 자원에 접근할 수 없는 최악의 상황이다.

이걸 막는 안전장치가 **Lease Time**(임대 시간)이다. "이 락은 최대 N초만 유효하고, N초가 지나면 누가 unlock을 안 불러도 Redis가 알아서 만료시킨다"는 뜻이다.

```java
lock.tryLock(waitTime, leaseTime, TimeUnit.SECONDS);
//           ↑ 락을 기다릴 시간 ↑ 락을 쥐고 있을 수 있는 최대 시간
```

이 랩의 [RedissonLockStockService](src/main/java/com/dev/lab/redis/lock/RedissonLockStockService.java)는 `tryLock(5, 3, TimeUnit.SECONDS)`를 쓴다 — 최대 5초 기다렸다가 실패하면 포기하고, 락을 잡았다면 최대 3초 뒤엔 자동으로 풀린다.

문제는 Lease Time을 너무 짧게 잡으면, 작업이 그 시간 안에 안 끝났을 때 **다른 서버가 아직 처리 중인 자원의 락을 가로채 버리는** 사고가 난다. 반대로 너무 길게 잡으면, 정말로 서버가 죽었을 때 그만큼 오래 자원이 잠겨 있는다.

Redisson은 이 딜레마를 **Watchdog(감시견)** 으로 푼다. `tryLock()`을 **leaseTime 없이** 호출하면(`lock.lock()` 또는 `tryLock(waitTime, unit)`), Redisson은 기본 30초짜리 락을 걸어두고, 락을 쥔 스레드가 살아있는 동안 10초마다 자동으로 만료 시간을 30초로 다시 연장한다(이게 "감시견이 순찰 돈다"는 이름의 유래). 스레드가 정상적으로 `unlock()`을 호출하면 감시가 멈추고 락이 즉시 풀리며, 스레드가 죽어서 갱신이 끊기면 최대 30초 뒤 자동 해제된다.

> **면접 답변 포인트**: "Lettuce로 직접 SETNX 반복문을 짜면 락 대기가 곧 Redis에 대한 폴링 부하로 이어집니다. Redisson은 락 해제 이벤트를 Pub/Sub으로 전파해 대기 스레드가 폴링 없이 깨어나게 하고, Watchdog으로 락을 쥔 프로세스가 죽었을 때의 영구 잠금 문제와 '작업이 안 끝났는데 락이 만료되는' 문제 사이의 균형을 자동으로 맞춰줍니다. 다만 저는 이 랩에서는 leaseTime을 명시적으로 짧게 줘서 Watchdog을 끄고, 대신 임계 구역을 짧게 유지하는 방식을 택했습니다 — 락 점유 시간이 예측 가능할 때는 명시적 lease가 더 단순하고 디버깅하기 쉽기 때문입니다."

---

## 3. Redis 데이터 구조 및 캐싱 전략

### StringRedisTemplate과 TTL — 왜 만료 시간을 꼭 같이 설정해야 하나

[SimpleCacheStore](src/main/java/com/dev/lab/redis/cache/SimpleCacheStore.java)는 `StringRedisTemplate.opsForValue().set(key, value, ttl)`로 값을 저장한다. TTL 없이 그냥 저장하면 어떻게 될까 — 그 키는 **누가 명시적으로 지우기 전까지 Redis 메모리에 영원히 남는다.**

캐시는 원본 데이터(DB 등)의 사본일 뿐이다. TTL이 없으면 두 가지 문제가 겹친다.

1. **메모리 누수**: 자주 안 쓰는 키까지 계속 쌓여서 Redis 메모리가 무한정 늘어난다
2. **정합성 붕괴**: 원본이 바뀌었는데 캐시는 옛날 값 그대로 남아, 캐시 무효화 로직을 놓치면 영원히 stale한 데이터를 서빙한다

그래서 캐시에는 거의 항상 TTL을 건다 — "이 사본은 N초까지만 믿을 수 있다"는 약속을 Redis가 대신 지켜주게 하는 것이다. [RedisCacheTest](src/test/java/com/dev/lab/redis/cache/RedisCacheTest.java)는 TTL 이전/이후 조회 결과가 달라지는 것을 직접 검증한다.

### 캐시 스탬피드(Cache Stampede) — TTL이 만들어내는 또 다른 함정

TTL을 걸었다고 끝이 아니다. 조회량이 아주 많은 인기 키 하나가 **정확히 같은 순간에 만료**되면 무슨 일이 벌어질까?

- 그 키를 찾는 요청 수백~수천 개가 동시에 캐시 미스를 겪는다
- 캐시 미스니까 모든 요청이 원본(DB)으로 몰려간다
- DB가 순간적으로 수백~수천 배의 부하를 맞고 응답 지연 또는 다운으로 이어진다

이게 캐시 스탬피드(또는 "Thundering Herd" 문제)다. 인기 상품 하나의 캐시가 만료되는 순간 DB가 무너지는 흔한 장애 시나리오다.

간단한 완화 전략들:

| 전략 | 아이디어 |
|---|---|
| **TTL 지터(Jitter)** | 모든 키의 TTL을 똑같이 300초로 주지 말고, `300 ± 랜덤(0~30)`초처럼 흩뿌려서 동시 만료를 방지 |
| **분산 락으로 원본 조회 보호** | 캐시 미스 시 아무나 DB를 조회하는 게 아니라, "이 키를 갱신할 권한"을 락 하나만 갖게 하고 나머지는 락을 쥔 요청이 채워놓은 캐시를 기다림 — 2절에서 다룬 Redisson 분산 락을 캐시 갱신 보호에도 그대로 응용할 수 있다 |
| **논리적 만료(Logical TTL)** | Redis 키 자체는 만료시키지 않고, 값 안에 "만료 시각" 필드를 같이 저장. 만료가 지난 걸 감지한 요청 하나만 백그라운드로 갱신하고, 나머지는 오래됐지만 있는 값을 그대로 반환(Stale-While-Revalidate) |

> **면접 답변 포인트**: "TTL은 캐시 정합성을 지키는 데 필수지만, 인기 키가 동시에 만료되면 그 순간 요청이 전부 DB로 쏠리는 캐시 스탬피드가 발생할 수 있습니다. 저는 TTL에 랜덤 지터를 섞어 만료 시점을 분산시키거나, 캐시 갱신 자체를 분산 락으로 감싸 '한 요청만 DB를 때리고 나머지는 갱신된 캐시를 기다리게' 하는 방식으로 완화합니다. 완전히 막고 싶다면 논리적 만료 방식으로 캐시가 비는 순간 자체를 없앨 수도 있습니다."

---

## 4. 실습 테스트 결과 분석

`RedissonLockTest`는 재고 100개를 100개 스레드가 각각 1개씩 동시에 차감하도록 구성했다 — 모두 정상적으로 처리되면 최종 재고는 정확히 0이어야 한다.

### 4-1. 분산 락 미적용 — StockService.decreaseWithoutLock()

`get(현재 재고) → -1 → set` 세 단계가 원자적이지 않다. 여러 스레드가 같은 재고 값을 동시에 읽고 각자 -1 한 값을 덮어쓰면, 먼저 반영된 차감이 뒤이은 스레드에 의해 지워진다 — [1절의 CounterConcurrencyTest](CONCURRENCY_LAB_NOTES.md#1-race-condition과-synchronized--reentrantlock-비관적-락), [3절의 UnsafeWordCounter](CONCURRENCY_LAB_NOTES.md#3-hashmap-vs-concurrenthashmap)에서 본 것과 정확히 같은 유형의 Lost Update가, 이번엔 JVM 메모리가 아니라 **Redis 위에서** 재현된다.

### 4-2. 분산 락 적용 — RedissonLockStockService.decreaseWithLock()

`RLock.tryLock()`으로 "재고 조회 → 차감 → 저장" 전체를 감싸, 한 순간에 오직 한 스레드(=한 서버 인스턴스라고 가정)만 이 구간에 들어갈 수 있게 만든다. 100개 스레드가 몰려도 Redis 안에서 순서대로 처리되어 재고는 정확히 0으로 떨어진다.

### 실제 실행 결과

```
[StockService]             기대 재고: 0 / 실제 재고: 99
[RedissonLockStockService] 기대 재고: 0 / 실제 재고: 0 / 분산 락 처리 소요 시간: 1044ms
```

100번의 무락(無lock) 차감 중 딱 한 번만 반영되고 나머지 99번은 서로 덮어써서 증발했다 — 최악의 경우 100개의 스레드가 전부 같은 최초 값(100)을 읽고 각자 99를 써버리면 이론상 결과는 여전히 "99"가 될 수 있는데, 실제로도 거의 그 극단에 가깝게 나온 것이다. 분산 락을 적용하면 100개 요청이 전부 직렬화되어 정확히 0이 되지만, 그 대가로 로컬 JVM 락([ReentrantLockTest](src/test/java/com/dev/lab/lock/ReentrantLockTest.java)는 마이크로초 단위)과 비교가 안 될 정도로 느려진다 — 락/조회/저장/해제 각 단계가 Redis와의 네트워크 왕복을 거치면서 100건이 순차 처리되는 데 총 1초가 넘게 걸렸다. 이게 바로 아래 소절에서 설명하는 "분산 락의 근본적인 트레이드오프"다.

> **환경 트러블슈팅 — 이 수치를 얻기까지 겪은 3가지 문제**
>
> 코드만 잘 짜면 끝일 줄 알았는데, 이 컴퓨터(Windows + Docker Desktop)에서 실제로 테스트를 돌리려니 아래 세 가지 문제를 순서대로 만났다. 다른 환경에서 이 랩을 따라 하다 막힌다면 십중팔구 같은 문제다.
>
> **① Windows의 "통로(Pipe)"와 Testcontainers가 서로 말이 안 통했다**
>
> Windows에서는 Java 프로그램(Testcontainers)이 Docker Desktop과 대화할 때 보통 Named Pipe(`npipe://...`)라는 전용 통로를 쓴다. 그런데 이 컴퓨터의 최신 Docker Desktop과 Testcontainers의 통신 방식이 서로 안 맞아서, 통로를 열어달라고 요청할 때마다 `BadRequestException (Status 400)` — 즉 "무슨 말인지 못 알아듣겠다"는 응답만 돌아왔다. 신기한 건 터미널에서 `docker` 명령어로는 멀쩡히 되는데, 자바 코드로만 안 되는 상황이었다는 것이다.
>
> **해결**: Named Pipe 통로를 포기하고 **TCP 통로**를 새로 열었다.
> - Docker Desktop 설정(Settings → General)에서 "Expose daemon on tcp://localhost:2375 without TLS"를 켰다. Docker에게 "이 포트로도 말 걸어도 돼"라고 허락하는 옵션이다.
> - `~/.testcontainers.properties` 파일에 `docker.host=tcp://localhost:2375`라고 적어서 Testcontainers에게 "Named Pipe 말고 이 TCP 주소로 연결해"라고 알려줬다.
> - 주의할 점 하나: 이 파일에 `docker.client.strategy=NpipeSocketClientProviderStrategy`처럼 통로를 못박는 설정이 남아 있으면, TCP 주소를 알려줘도 무시하고 계속 Named Pipe만 고집한다. 그 줄은 반드시 지워야 한다.
>
> **② 포트 번호를 헷갈렸다 (2375 ≠ 6379)**
>
> 방금 Docker와 대화하는 통로를 2375번 포트로 열다 보니, 테스트 코드 안에서 "Redis 컨테이너가 쓰는 포트"까지 실수로 2375로 바꿔버렸다. 이 둘은 전혀 다른 포트다.
>
> | 포트 | 역할 |
> |---|---|
> | **2375** | 내 컴퓨터가 Docker "엔진"에게 "컨테이너 띄워줘"라고 지시할 때 쓰는 포트 |
> | **6379** | 그렇게 띄워진 컨테이너 **안에서** Redis가 클라이언트를 기다리는 포트 |
>
> `withExposedPorts(2375)`로 잘못 되어 있던 걸 `withExposedPorts(6379)`로 되돌리자 Redis 컨테이너에 제대로 접속됐다.
>
> **③ 라이브러리 버전이 최신 Docker Desktop을 못 따라갔다**
>
> 통로도 뚫고 포트도 맞췄는데 여전히 같은 400 에러가 났다. 원인은 Testcontainers 1.20.4에 들어있는 "Docker와 대화하는 부품"(docker-java 클라이언트)이, 이 컴퓨터에 깔린 최신 Docker Desktop이 쓰는 대화 방식(API 버전)을 아직 이해하지 못해서였다. `build.gradle.kts`에서 `testcontainersVersion`을 `1.20.4` → `1.21.4`로 올리자 최신 Docker Desktop과 정상적으로 대화가 됐다.
>
> **한 줄 정리**: (1) 통로를 Named Pipe에서 TCP로 바꾸고, (2) Docker 엔진 포트(2375)와 Redis 포트(6379)를 헷갈리지 않게 정리하고, (3) Testcontainers 버전을 최신 Docker Desktop과 맞춰서 해결했다.

**소요 시간을 읽는 법**: 100개 스레드가 "동시에" 락을 요청하지만, 임계 구역(재고 조회~저장)은 한 번에 한 스레드만 통과하므로 사실상 **100번의 요청이 순차적으로 직렬화**된다. 즉 총 소요 시간은 대략 `100 × (락 획득 + Redis GET + Redis SET + 락 해제 왕복 시간)`에 수렴한다. JVM 메모리 기반 락([ReentrantLockTest](src/test/java/com/dev/lab/lock/ReentrantLockTest.java))이 마이크로초 단위로 끝나는 것과 달리, 분산 락은 매 단계가 네트워크 왕복(Redis와의 TCP 통신)을 거치므로 밀리초 단위로 훌쩍 늘어난다 — **분산 락의 근본적인 트레이드오프**: 여러 서버에 걸친 정합성을 얻는 대가로 네트워크 지연을 지불한다는 뜻이다.

> **면접 답변 포인트**: "분산 락은 JVM 락보다 훨씬 느립니다. 매 락 획득/해제가 Redis와의 네트워크 왕복을 거치기 때문입니다. 그래서 분산 락은 '반드시 여러 서버에 걸쳐 정합성이 필요한 짧은 임계 구역'에만 최소한으로 적용하고, JVM 로컬에서 해결 가능한 문제는 굳이 분산 락을 쓰지 않는 게 원칙입니다. 이 랩에서도 재고 조회~차감이라는 최소한의 구간만 락으로 감쌌지, 그 앞뒤의 로깅이나 검증 로직까지 락 안에 넣지 않았습니다."

---

## 한 장 요약

| 개념 | 핵심 아이디어 | 이 랩에서 확인한 것 |
|---|---|---|
| 분산 락의 필요성 | JVM 락은 프로세스 경계를 못 넘는다 → 공유 저장소에 락을 둬야 한다 | 재고 값을 Redis에 두고 여러 스레드로 다중 서버를 시뮬레이션 |
| Lettuce(Spin) vs Redisson(Pub/Sub) | 폴링 재시도 vs 이벤트 기반 대기 | Redisson `RLock`이 Pub/Sub 대기를 내장 |
| Lease Time / Watchdog | 락을 쥔 프로세스가 죽어도 영구 잠금을 방지 | `tryLock(5, 3, SECONDS)`로 명시적 lease 사용 |
| TTL 기반 캐싱 | 캐시는 원본의 유효기간이 있는 사본이어야 한다 | `SimpleCacheStore` + TTL 만료 후 자동 삭제 검증 |
| 캐시 스탬피드 | 인기 키의 동시 만료가 DB에 부하를 몰아준다 | 지터 TTL / 분산 락 기반 갱신 보호 전략 정리 |
| 분산 락의 비용 | 네트워크 왕복만큼 JVM 락보다 느리다 | 100개 요청이 직렬화되며 소요 시간이 누적되는 것을 실측 |

이 문서는 [CLAUDE.md](CLAUDE.md) 로드맵의 2단계(Spring Boot 심화) 실습 결과이며, 실제 코드는 `com.dev.lab.redis.lock`, `com.dev.lab.redis.cache` 패키지에 있다. 함께 보면 좋은 문서: [CONCURRENCY_LAB_NOTES.md](CONCURRENCY_LAB_NOTES.md)(1단계 JVM 메모리 락).
