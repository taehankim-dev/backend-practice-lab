package com.dev.lab.scenario.replicalag;

import java.util.List;

import org.springframework.transaction.annotation.Transactional;

/**
 * 문서 3장 "틀리기 쉬운 접근 (Master/Replica row 개수 비교)".
 * 두 DB의 전체 row 개수가 같으면 "복제가 끝났다"고 보고 Replica로, 다르면 Master로 읽는다.
 * 평소엔 잘 동작하는 것처럼 보이지만, 확인하고 싶은 건 "전체 개수 일치"가 아니라 "내 쓰기의 반영 여부"라서 틀린다.
 * 테스트가 그 틀리는 순간(다른 사용자 row 삭제 + 내 row 추가가 겹쳐 개수가 우연히 같아지는 경우)을 재현한다.
 *
 * (작업 순서 4/7 — package-info.java 참고) TODO:
 * 1) createOrder(): ReplicaReadOrderService와 동일.
 * 2) getMyOrders(): 읽기 전용 트랜잭션 안에서,
 * - fakeReplication의 두 count 메서드로 Master/Replica 개수를 비교한다.
 * - 다르면 ReplicationRoutingContext로 Master 강제 신호를 켠다. 반드시 첫 조회 쿼리보다 먼저 켜야 한다.
 * - 조회 후에는 성공/예외와 무관하게 신호를 정리한다.
 * 생각해볼 것(테스트 범위 밖): 이 비교 자체가 매 요청마다 COUNT(*) 두 번이다. 읽기 부하를 줄이려고 Replica를 둔 건데?
 */
public class RowCountComparisonOrderService {

  private final OrderJdbcRepository orderJdbcRepository;
  private final FakeReplication fakeReplication;

  public RowCountComparisonOrderService(OrderJdbcRepository orderJdbcRepository, FakeReplication fakeReplication) {
    this.orderJdbcRepository = orderJdbcRepository;
    this.fakeReplication = fakeReplication;
  }

  @Transactional
  public Long createOrder(Long userId, String itemName) {
    Long orderId = orderJdbcRepository.save(userId, itemName);
    return orderId;
  }

  @Transactional(readOnly = true)
  public List<Order> getMyOrders(Long userId) {
    long masterOrderCount = fakeReplication.masterOrderCount();
    long replicaOrderCount = fakeReplication.replicaOrderCount();

    // 신호를 켜는 지점부터 try 안에 둔다 — 켠 뒤 try에 들어가기 전에 예외가 날 여지 자체를 없애기 위해서다.
    // 신호를 켜지 않은 경우의 clear()는 remove()라 부작용이 없다.
    try {
      if (masterOrderCount != replicaOrderCount) {
        ReplicationRoutingContext.forceMaster();
      }
      return orderJdbcRepository.findByUserId(userId);
    } finally {
      ReplicationRoutingContext.clear();
    }
  }
}
