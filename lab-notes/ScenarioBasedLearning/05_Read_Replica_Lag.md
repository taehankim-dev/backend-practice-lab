# Update : 26.08.27

---
# 주문 직후 "내 주문 목록"에 안 보이는 현상 (Read Replica Lag)

## 1. 개요 및 문제 상황
- **시스템 구조**:
  ```
                      ┌─→ Write → Master DB (MySQL)
  Client → Spring Boot App                    │
                      └─→ Read  → Read Replica (MySQL, 비동기 복제)
  ```
  ```java
  @Transactional
  public Long createOrder(OrderRequest request) {
      Order order = orderRepository.save(new Order(request)); // Master에 저장
      return order.getId();
  }

  @Transactional(readOnly = true)
  public List<OrderResponse> getMyOrders(Long userId) {
      return orderRepository.findByUserId(userId); // readOnly=true → Replica에서 조회
  }
  ```
- **발생 문제**: 읽기 부하 분산을 위해 Read/Write Splitting을 도입한 뒤, 사용자가 주문 완료 직후 "내 주문 목록"을 조회하면 방금 만든 주문이 보이지 않는 CS가 꾸준히 발생. 몇 초 뒤 새로고침하면 정상적으로 보임.

## 2. 레이어별 원인 분석 및 CS 개념
- **문제 발생 레이어**: DB 계층 (Master-Replica 간 복제)
- **관련 핵심 CS 원리**:
  - **Replication Lag(복제 지연)**: Master → Replica 복제는 보통 비동기로 이루어지기 때문에, "쓰기가 커밋됐다"는 것과 "그 데이터가 Replica에 반영됐다"는 것 사이에는 항상 시간차가 존재함.
  - **Eventual Consistency(최종적 일관성)**: "언젠가는 같아지지만 그 순간엔 다를 수 있다"는 일관성 모델. CAP 이론 관점에서, 읽기 성능/가용성(Read Replica로 부하 분산)을 얻는 대신 강한 일관성을 포기한 설계적 선택.

## 3. 해결 방안 및 Trade-off

### 방안: Read-Your-Writes Consistency (쓰기 직후 일정 기간 Master로 읽기 라우팅)
- **동작 방식**: "내가 방금 쓴 데이터는 적어도 나 자신에게는 즉시 보여야 한다"는 요구사항을 만족시키기 위해, 쓰기 직후 일정 기간 그 사용자의 읽기 요청을 Replica가 아닌 Master로 보낸다.
- **장점**: 사용자 입장에서 "내가 쓴 게 사라졌다"는 체감 문제를 해결.
- **단점/한계**: 이 기간 동안 Master가 원래 Replica가 떠맡아야 했던 읽기 부하를 대신 떠안게 되어, Read Replica 도입 목적(Master 부하 분산)이 해당 사용자에 한해 일시적으로 무력화됨.

### "언제 다시 Replica로 돌아갈지" 판단하는 방법
- **틀리기 쉬운 접근 (Master/Replica row 개수·인덱스 비교)**: 두 가지 문제가 있음.
  1. 정확성 문제 — 전체 row 개수가 같다고 해서 "내가 방금 쓴 그 데이터"가 복제됐다는 보장이 없음(동시에 다른 쓰기/삭제가 일어나면 숫자가 우연히 맞거나 틀릴 수 있음). 확인하고 싶은 건 "전체 개수 일치 여부"가 아니라 "이 특정 쓰기의 반영 여부".
  2. 비용 문제 — 매 요청마다 두 DB의 카운트(특히 `COUNT(*)`)를 비교하는 것 자체가 무거운 연산이라 오히려 손해가 큼.
- **① 시간 기반 방식 (실무에서 가장 흔함)**: 복제 완료 여부를 정밀하게 확인하려 하지 않고, "쓰기 후 N초(또는 해당 요청-응답 사이클 동안)는 무조건 Master로 읽는다"는 단순 규칙만 둠. 확인 로직이 없어 구현이 단순.
- **② 정밀한 방식 (MySQL 복제 위치 추적)**: 쓰기 커밋 직후 Master의 복제 위치(GTID)를 기록해두고, Replica 조회 전 `WAIT_FOR_EXECUTED_GTID_SET(...)` 등으로 Replica가 그 위치까지 따라왔는지 확인. 정확하지만 매 읽기마다 확인 로직이 추가되는 복잡도 발생.
- 대부분의 서비스는 "완벽하게 안다"보다 "실용적으로 충분히 안전한 시간만큼 Master를 본다"는 절충인 ①을 선택.

## 4. 기술 면접 대비 요약 (Key Takeaway)
- **Q. Read Replica를 도입했는데 쓰기 직후 조회 시 데이터가 안 보이는 문제는 왜 생기고 어떻게 해결하나요?**
- **A.** Master→Replica 복제가 비동기로 이루어져 생기는 Replication Lag 때문이며, 이는 Read Replica 구조가 강한 일관성 대신 읽기 성능/가용성을 택한 결과인 최종적 일관성(Eventual Consistency)의 전형적 증상이다. 해결책은 Read-Your-Writes Consistency 패턴 — 쓰기 직후 일정 기간 해당 사용자의 읽기를 Master로 라우팅하는 것이며, 실무에서는 정밀한 복제 위치 추적보다 "쓰기 후 N초간 Master를 본다"는 단순한 시간 기반 휴리스틱을 더 흔히 사용한다. 이 기간 동안 Master가 Replica의 부하를 대신 떠안는다는 트레이드오프가 있다.
---
