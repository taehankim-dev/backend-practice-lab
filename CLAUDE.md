# CLAUDE.md

이 문서는 `backend-practice-lab` 프로젝트에서 Claude Code가 작업할 때 반드시 준수해야 할 규칙을 정의한다.

## 1. Project Overview & Goal

`backend-practice-lab`은 면접 복기 과정에서 드러난 기술적 공백(동시성 제어, 락, 백엔드 핵심 개념)을 직접 코드로 구현하고 테스트로 검증하는 **기술 실습실(Lab)**이다. 실무 서비스가 아니라 "개념을 코드로 증명하는 것"이 목적이므로, 완성도보다 개념의 정확한 재현과 검증을 우선한다.

### 학습 단계별 로드맵

- **1단계 (현재): 동시성 및 락 실습** — 외부 RDB 연동 없이 순수 Java/Spring 객체 수준에서 진행한다.
  - `synchronized`, `ReentrantLock`, `AtomicInteger`, `ConcurrentHashMap` 등을 직접 적용/비교
  - `ExecutorService`, `CountDownLatch` 등으로 멀티스레드 환경을 구성해 Race Condition을 재현하고 해결
  - 메모리 객체의 `version` 필드를 이용해 낙관적 락(Optimistic Lock) 메커니즘을 자체 구현하고 검증

- **2단계: Spring Boot 심화 및 백엔드 아키텍처 실습** 
  - 지속적으로 새로운 주제를 추가하며 확장

- **3단계: Docker 기반 로컬 배포/운영 실습** — AWS 등 실제 클라우드는 쓰지 않는다. 사용자의 데스크탑/노트북에서 Docker Desktop으로만 진행한다. (26.12.07 변경)
  - Docker, Nginx 등을 이용한 컨테이너 기반 배포/운영 실습

새 단계로 넘어갈 때 이전 단계 코드를 삭제하지 않는다. 각 단계는 독립된 실습 결과물로 누적된다.

## 2. Tech Stack & Environment

- **Language**: Java 21 (toolchain 고정)
- **Framework**: Spring Boot 4.0.3, Spring Framework 기반 WebMvc
- **Build**: Gradle (Kotlin DSL, `build.gradle.kts`)
- **DB / Persistence**: Spring Data JPA, MySQL(runtime), 테스트는 H2 in-memory
- **Cache**: Spring Cache + Caffeine
- **모듈 구조 검증**: Spring Modulith (actuator/observability 포함)
- **문서화**: springdoc-openapi (webmvc-ui)
- **관측**: Spring Boot Actuator
- **테스트**: JUnit 5, Spring Boot Test, MockMvc(WebMvc slice), AssertJ, Mockito, Awaitility(비동기 검증), ArchUnit(아키텍처 규칙 검증)
- **기타**: Lombok

실행 환경은 로컬 단일 인스턴스를 기본으로 하며, 1단계 실습은 별도 인프라(DB, AWS) 없이 순수 JVM 프로세스 안에서 동작해야 한다.

## 3. Core Development Guidelines

### 3.1 실습 코드 작성 원칙

- 1단계 동시성/락 실습은 **RDB 의존성을 두지 않는다.** 상태는 메모리 객체(POJO, `AtomicInteger`, `ConcurrentHashMap` 등)로 표현하고, DB 트랜잭션/락(비관적 락, `@Version` 등)이 필요한 실습은 2~3단계 이후로 미룬다.
- 동시성 재현에는 `ExecutorService`(고정 스레드 풀)와 `CountDownLatch`(모든 스레드 동시 시작/완료 대기)를 적극 활용한다. `Thread.sleep`으로 타이밍을 흉내내지 않는다.
- 하나의 실습 주제(예: "synchronized로 Race Condition 해결")는 다음 세 가지를 한 세트로 구성한다:
  1. 문제를 재현하는 미적용 버전
  2. 해결책을 적용한 버전
  3. 두 버전의 정합성 차이를 같은 조건(스레드 수, 반복 횟수)에서 비교하는 테스트

### 3.2 동시성 테스트 코드 (필수)

- 모든 동시성/락 실습 모듈은 **락 적용 전/후를 모두 포함하는 JUnit 5 테스트**를 함께 작성한다.
- 테스트는 다음을 명시적으로 검증해야 한다:
  - 기대 결과값(예: 정확한 카운트, 정확한 잔액)
  - 락 미적용 시 실패(정합성 깨짐)가 재현됨을 보여주는 테스트
  - 락 적용 시 항상 통과함을 보여주는 테스트
- 스레드 수, 반복 횟수 등은 테스트 상단에 상수로 선언해 실행마다 조건이 흔들리지 않게 한다.

### 3.3 패키지 격리

각 기술 개념 실습은 독립된 패키지로 분리하여 서로의 코드에 의존하지 않게 한다.

```
com.dev.lab.lock       // synchronized, ReentrantLock 등
com.dev.lab.concurrent // AtomicInteger, ConcurrentHashMap 등
com.dev.lab.optimistic // 메모리 기반 Optimistic Lock (version 필드)
com.dev.lab.scenario   // lab-notes/ScenarioBasedLearning 문서의 장애 시나리오 재현 (하위: scenario.lostupdate, scenario.deadlock 등 시나리오별 패키지)
```

새 주제를 추가할 때는 기존 패키지를 확장하기보다 새 하위 패키지를 만든다. 실습 목적상 패키지 간 재사용/공통화는 지양한다.

### 3.4 시나리오 학습 하네스

`com.dev.lab.scenario.*`와 `lab-notes/ScenarioBasedLearning/`에 관련된 작업은 레포 루트의 하네스 파일을 따른다. 둘 다 그 자체로 완결된 프롬프트이므로, 새 세션에서 이 작업을 시작할 때는 먼저 해당 파일을 읽는다.

- `ScenarioSkills.md` — `lab-notes/ScenarioBasedLearning/`에 새 장애 시나리오 문서를 추가하는 Q&A 학습(인터뷰어 역할극) 세션용 하네스.
- `ScenarioBasedLearningSkills.md` — 그 문서들을 `com.dev.lab.scenario.*` 코드로 직접 구현·복습하는 작업용 하네스(힌트 전용 스캐폴딩, 작업 순서, 리뷰 절차 포함).

## 4. Code Style & Rules

- 주석은 **"무엇을 하는지"가 아니라 "왜 이 방식을 택했는지, 어떤 장애를 막는지"**를 설명한다. 예: `// synchronized 없이 실행 시 -12345 같은 오차가 발생 — read-modify-write가 원자적이지 않기 때문`
- 코드 자체로 읽히는 내용(getter, 단순 로직)에는 주석을 달지 않는다.
- 화려한 프레임워크 기능보다 Java/Spring의 기본 원리를 그대로 드러내는 코드를 우선한다. 예를 들어 분산락 라이브러리 대신 `ReentrantLock`을 먼저 이해하고 구현한다.
- 불필요한 추상화(인터페이스, 팩토리, 전략 패턴 등)를 실습 코드에 미리 도입하지 않는다. 개념 하나당 클래스 하나로 단순하게 유지한다.
- 새 실습을 추가할 때 기존 실습 코드를 리팩터링하지 않는다. 각 실습은 그 시점의 이해를 보여주는 독립된 기록이다.

## 5. Commands

```bash
# 빌드
./gradlew build

# 전체 테스트 실행
./gradlew test

# 특정 클래스 테스트 실행
./gradlew test --tests "com.dev.lab.lock.*"

# 특정 테스트 메서드 실행
./gradlew test --tests "com.dev.lab.lock.SynchronizedCounterTest.동시성_100개_스레드_카운트_정확성_검증"

# 애플리케이션 실행
./gradlew bootRun

# 빌드 캐시 정리
./gradlew clean
```
