package com.dev.lab.scenario.replicalag;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 문서 3장 방안 ② — 정밀한 방식 (MySQL 복제 위치 추적, GTID 대용).
 * 쓰기 커밋 직후 Master의 복제 위치를 사용자별로 기록해두고, 읽기 전에 Replica가 그 위치까지 따라왔는지 확인한다.
 * 따라왔으면 시간과 무관하게 즉시 Replica, 아직이면 Master. (실제 MySQL의
 * WAIT_FOR_EXECUTED_GTID_SET처럼 "기다리기" 대신
 * 이 랩에서는 Master로 우회한다 — 테스트가 블로킹 없이 결정적으로 돌게 하기 위해서다)
 *
 * (작업 순서 6/7 — package-info.java 참고) TODO:
 * 1) 필드: 사용자 ID → 그 사용자가 마지막으로 쓴 시점의 Master 복제 위치를 담을 맵. 동시 접근 안전해야 한다.
 * 같은 사용자가 연달아 쓰면 위치가 뒤로 가면 안 된다(더 큰 값만 남도록 합치는 맵 API가 있다).
 * 2) createOrder(): 쓰기 트랜잭션에서 저장하고 id를 반환한다. 위치 기록은 "커밋 직후"에 해야 한다.
 * - fakeReplication.masterExecutedPosition()은 라우팅과 무관한 별도 커넥션으로 읽는다.
 * 커밋 전에 부르면 내 insert가 보일까? 안 보이면 기록되는 위치는? 그 위치로 판단하면 어떤 일이 생길까?
 * - 현재 트랜잭션에 "커밋 후 콜백"을 등록하는 API가 TransactionSynchronizationManager에 있다.
 * 3) getMyOrders(): 읽기 전용 트랜잭션 안에서,
 * - 기록된 위치가 있고 fakeReplication.replicaAppliedPosition()이 그보다 작으면 Master 강제 신호를
 * 켠다(첫 조회 쿼리 전에).
 * - 기록이 없거나 Replica가 이미 따라왔으면 Replica.
 * - 조회 후에는 성공/예외와 무관하게 신호를 정리한다.
 * 생각해볼 것(테스트 범위 밖): 서버가 여러 대면 이 맵은 어디에 있어야 할까? (실무에선 세션/쿠키/응답 헤더로 위치를 들고 다니기도
 * 한다)
 */
public class GtidTrackingReadYourWritesOrderService {

  private final OrderJdbcRepository orderJdbcRepository;
  private final FakeReplication fakeReplication;

  private final Map<Long, Long> userWritePosition = new ConcurrentHashMap<>();

  public GtidTrackingReadYourWritesOrderService(OrderJdbcRepository orderJdbcRepository,
      FakeReplication fakeReplication) {
    this.orderJdbcRepository = orderJdbcRepository;
    this.fakeReplication = fakeReplication;
  }

  @Transactional
  public Long createOrder(Long userId, String itemName) {
    Long orderId = orderJdbcRepository.save(userId, itemName);
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCommit() {
        long pos = fakeReplication.masterExecutedPosition();
        // put은 무조건 덮어써서, 같은 사용자의 두 커밋 콜백 순서가 뒤집히면 위치가 뒤로 갈 수 있다(6 → 5).
        // merge는 "기존 값과 새 값 중 무엇을 남길지"를 키 단위로 원자적으로 정하므로, 항상 더 큰 위치만 남는다.
        userWritePosition.merge(userId, pos, Math::max);
      }
    });

    return orderId;
  }

  @Transactional(readOnly = true)
  public List<Order> getMyOrders(Long userId) {
    Long userPos = userWritePosition.get(userId);

    try {
      if (userPos != null && userPos > fakeReplication.replicaAppliedPosition()) {
        ReplicationRoutingContext.forceMaster();
      }

      return orderJdbcRepository.findByUserId(userId);
    } finally {
      ReplicationRoutingContext.clear();
    }
  }
}
