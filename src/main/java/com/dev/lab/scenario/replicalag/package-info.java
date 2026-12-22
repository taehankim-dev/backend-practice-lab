/**
 * lab-notes/ScenarioBasedLearning/05_Read_Replica_Lag.md 재현.
 * Read/Write Splitting(쓰기 → Master, readOnly 읽기 → Replica)을 도입한 뒤, 비동기 복제 지연(Replication Lag) 때문에
 * "주문 직후 내 주문 목록에 방금 만든 주문이 안 보이는" 현상을 재현하고,
 * 문서의 틀리기 쉬운 접근(Master/Replica row 개수 비교), 방안 ①(시간 기반 Read-Your-Writes),
 * 방안 ②(복제 위치 추적 — GTID 대용)를 각각 구현해 증명한다.
 *
 * MySQL 두 대 + 실제 복제 대신, 이름이 다른 H2 인메모리 DB 두 개를 Master/Replica로 쓴다.
 * 복제는 자동으로 일어나지 않고 FakeReplication.replicateAll()/replicateUpTo()를 호출해야만 일어난다 —
 * 그래서 "복제가 아직 안 된 순간"을 Thread.sleep 없이 결정적으로 만들 수 있다.
 *
 * 미리 제공되는 보일러플레이트(건드리지 않는다): Order, DataSourceType, OrderJdbcRepository, FakeReplication.
 * Spring 빈 등록(@Configuration)은 테스트 안에 있다 — 앱 전체 DataSource 자동 설정과 충돌하지 않게 하기 위해서다.
 *
 * 작업 순서 (이 순서대로 진행하세요):
 *   1. ReplicationRoutingContext — "이번 읽기는 무조건 Master로" 라는 강제 신호를 스레드별로 들고 있는 홀더.
 *      forceMaster() → isMasterForced() → clear() 순으로 작성한다.
 *   2. ReplicationRoutingDataSource
 *      2-1. determineCurrentLookupKey() — 강제 신호 > 현재 트랜잭션의 readOnly 여부 순으로 MASTER/REPLICA를 고른다.
 *      2-2. createLazyRoutingDataSource() — 라우팅 DataSource를 조립하고 한 겹 더 감싸서 돌려준다.
 *      → 이 단계 전에는 테스트 컨텍스트 자체가 뜨지 않는다(모든 테스트가 UnsupportedOperationException으로 실패).
 *   3. ReplicaReadOrderService — 문서 1장 코드 그대로의 미적용 버전.
 *      → 여기까지 하고 테스트를 돌려 "쓰기_트랜잭션은_Master로..." 와 "Replica만_보는_구조에서는..." 이 GREEN인지 확인한다.
 *        라우팅 테스트가 실패하면 2-2의 "한 겹 더 감싸기"가 왜 필요한지부터 확인한다.
 *   4. RowCountComparisonOrderService — 문서 3장의 "틀리기 쉬운 접근". 평소엔 되는 것처럼 보이다가
 *      다른 쓰기/삭제가 겹치면 틀린다는 걸 테스트로 확인한다.
 *   5. TimeBasedReadYourWritesOrderService — 방안 ①. 쓰기 후 N초 동안 그 사용자의 읽기만 Master로.
 *      createOrder() → getMyOrders() 순으로 작성한다.
 *   6. GtidTrackingReadYourWritesOrderService — 방안 ②. 커밋 직후의 Master 복제 위치를 기록해두고,
 *      Replica가 그 위치까지 따라왔는지로 판단한다. createOrder() → getMyOrders() 순으로 작성한다.
 *   7. ./gradlew test --tests "com.dev.lab.scenario.replicalag.*" 로 모든 테스트가 GREEN인지 확인한다.
 *      (동시성 테스트가 섞여 있으니 --rerun으로 몇 번 반복해 흔들리지 않는지까지 확인한다)
 */
package com.dev.lab.scenario.replicalag;
