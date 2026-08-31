# Update : 26.09.01

---
# 재고 차감 컨슈머의 메시지 중복 처리 (Kafka At-Least-Once)

## 1. 개요 및 문제 상황
- **시스템 구조**:
  ```
  Order Service → Kafka Topic(order-created) → Inventory Consumer → MySQL (재고 차감)
  ```
  ```java
  @KafkaListener(topics = "order-created", groupId = "inventory-service")
  public void handleOrderCreated(OrderCreatedEvent event) {
      inventoryService.decreaseStock(event.getProductId(), event.getQuantity()); // ① DB 반영
      // 리스너 컨테이너가 예외 없이 끝나면 Kafka에 offset을 커밋함 ②
  }
  ```
- **발생 문제**: 컨슈머가 ①(재고 차감 DB 반영)을 마쳤지만 ②(offset 커밋) 전에 인스턴스가 재시작되어, 같은 메시지가 재전달되면서 재고가 2번 차감됨.

## 2. 레이어별 원인 분석 및 CS 개념
- **문제 발생 레이어**: App ↔ 메시징 시스템 경계 — 서로 다른 두 시스템(DB, Kafka offset 저장소)에 걸친 쓰기가 원자적이지 않음.
- **관련 핵심 CS 원리**:
  - **At-Least-Once Delivery(최소 한 번 전달)**: Kafka의 기본 전달 보장. "메시지를 놓치지는 않겠다"는 보장이지 "딱 한 번만 전달하겠다"는 보장이 아니다. 컨슈머가 처리를 끝냈어도 offset 커밋을 확인하기 전까지 Kafka는 "처리 완료"로 간주하지 않으므로, 그 사이 장애가 나면 재전달하는 것이 Kafka 입장에서는 정상 동작.
  - **Dual Write Problem(이중 쓰기 문제)**: 우리 DB(재고 차감)와 Kafka의 offset 저장소, 서로 다른 두 시스템에 각각 쓰기를 해야 하는데 이 둘을 하나의 트랜잭션으로 묶을 방법이 없어서 발생. 재고 차감은 커밋됐는데 offset 커밋은 안 된 "둘 사이의 간극" 상태가 근본 원인.

## 3. 해결 방안: 멱등한 컨슈머 (Idempotent Consumer) 패턴

### 동작 방식
"이 메시지를 처리했는지"의 진실 여부를 Kafka의 offset(별개의 시스템)에 맡기지 않고, **우리 DB 트랜잭션 안으로 끌고 들어온다.** 멱등키(이벤트 고유 ID) 기록과 실제 비즈니스 로직(재고 차감)을 **같은 하나의 DB 트랜잭션**으로 묶는다.

```java
@KafkaListener(topics = "order-created", groupId = "inventory-service")
public void handleOrderCreated(OrderCreatedEvent event) {
    processedEventService.processIfNotDuplicate(event.getEventId(),
            () -> inventoryService.decreaseStock(event.getProductId(), event.getQuantity()));
}

@Transactional
public void processIfNotDuplicate(String eventId, Runnable businessLogic) {
    try {
        processedEventRepository.save(new ProcessedEvent(eventId)); // UNIQUE 제약
    } catch (DataIntegrityViolationException e) {
        return; // 이미 처리된 이벤트 → 스킵
    }
    businessLogic.run(); // 같은 트랜잭션 안에서 재고 감소까지 실행
}
```

### 왜 "같은 트랜잭션"이어야 하는가
- **커밋되면**: "이 이벤트를 처리했다"는 기록과 "재고 감소"가 함께 DB에 반영됨 — 둘이 따로 노는 상태가 생기지 않음.
- **롤백되면**(예: `decreaseStock`에서 예외 발생): 멱등키 기록도 함께 롤백되어 "처리 안 한 것"으로 남음. Kafka가 나중에 이 메시지를 재전달하면 정당하게 다시 처리를 시도할 수 있음(실패한 작업은 재시도되어야 하므로 원하는 동작).
- **재고 차감까지 커밋된 직후, offset 커밋 전에 죽으면**: Kafka가 같은 메시지를 재전달함. 재전달된 메시지가 다시 `processIfNotDuplicate`를 타면 `eventId`가 이미 DB에 있어 UNIQUE 제약 위반으로 INSERT 실패 → `decreaseStock()`은 호출조차 되지 않고 조용히 스킵됨.

### 장점 / 단점
- **장점**: Kafka는 "적어도 한 번 전달"만 책임지고, "정확히 한 번 처리"는 우리 DB 트랜잭션이 책임지는 구조로, Dual Write Problem을 "두 시스템을 동시에 맞추려는 시도" 대신 "한쪽(DB)을 유일한 진실 공급원으로 만드는" 방식으로 우회한다. 시나리오 2(결제 멱등키), 8(배치 중복 실행 방지)와 동일한 UNIQUE 제약 기반 패턴을 재사용한 것.
- **단점/한계**: 모든 컨슈머 로직에 이 멱등성 처리 코드를 개별적으로 추가해야 함. 멱등키를 저장하는 테이블이 계속 커지므로 오래된 기록에 대한 정리(TTL/배치 삭제) 정책이 필요.

## 4. 기술 면접 대비 요약 (Key Takeaway)
- **Q. 메시지 큐 컨슈머에서 메시지가 중복 처리되는 문제는 왜 생기고 어떻게 막나요?**
- **A.** Kafka 같은 메시지 브로커는 기본적으로 At-Least-Once Delivery를 보장하므로, 컨슈머가 비즈니스 로직을 처리한 뒤 offset을 커밋하기 전에 장애가 나면 같은 메시지가 재전달될 수 있다. 이는 DB와 브로커의 offset 저장소라는 서로 다른 두 시스템에 걸친 쓰기가 원자적이지 않아 생기는 Dual Write Problem이다. 해결책은 멱등한 컨슈머(Idempotent Consumer) 패턴 — 이벤트 고유 ID에 UNIQUE 제약을 건 테이블에 처리 기록을 남기는 것과 실제 비즈니스 로직을 같은 DB 트랜잭션으로 묶어, 메시지가 중복 전달되어도 두 번째 시도는 UNIQUE 제약에 걸려 실제 부작용 없이 스킵되도록 만드는 것이다.
---
