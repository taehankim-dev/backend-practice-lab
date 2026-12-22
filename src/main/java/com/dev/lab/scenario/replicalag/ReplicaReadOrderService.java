package com.dev.lab.scenario.replicalag;

import java.util.List;

import org.springframework.transaction.annotation.Transactional;

/**
 * 문제 재현용 미적용 버전 — 문서 1장 코드 그대로. 쓰기는 Master, readOnly 읽기는 무조건 Replica.
 * 복제가 따라오기 전에 읽으면 방금 만든 주문이 보이지 않는다.
 *
 * (작업 순서 3/7 — package-info.java 참고) TODO:
 * 1) createOrder(): 쓰기 트랜잭션 안에서 orderJdbcRepository.save(...)를 호출하고 생성된 id를
 * 반환한다.
 * 2) getMyOrders(): 읽기 전용 트랜잭션 안에서 orderJdbcRepository.findByUserId(...)를 반환한다.
 * 트랜잭션 속성은 문서 1장 코드를 그대로 따른다. 라우팅 분기 같은 건 아무것도 넣지 않는다.
 * 이 클래스는 @Service가 아니다 — 테스트 설정이 빈으로 등록하고, 그 과정에서 트랜잭션 프록시가 씌워진다.
 */
public class ReplicaReadOrderService {

  private final OrderJdbcRepository orderJdbcRepository;

  public ReplicaReadOrderService(OrderJdbcRepository orderJdbcRepository) {
    this.orderJdbcRepository = orderJdbcRepository;
  }

  @Transactional
  public Long createOrder(Long userId, String itemName) {
    Long orderId = orderJdbcRepository.save(userId, itemName);
    return orderId;
  }

  @Transactional(readOnly = true)
  public List<Order> getMyOrders(Long userId) {
    return orderJdbcRepository.findByUserId(userId);
  }
}
