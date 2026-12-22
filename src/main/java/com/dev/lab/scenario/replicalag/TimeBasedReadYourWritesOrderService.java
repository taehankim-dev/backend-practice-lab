package com.dev.lab.scenario.replicalag;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.transaction.annotation.Transactional;

/**
 * 문서 3장 방안 ① — 시간 기반 Read-Your-Writes (실무에서 가장 흔함).
 * 복제 완료 여부를 확인하지 않고, "쓰기 후 readYourWritesWindow 동안은 그 사용자의 읽기를 무조건 Master로" 라는
 * 규칙만 둔다.
 * 다른 사용자의 읽기는 그대로 Replica로 가야 한다(Master가 떠안는 부하를 그 사용자로 한정).
 *
 * 시간은 System.currentTimeMillis()가 아니라 주입받은 Clock으로 잰다 — 테스트가 Thread.sleep 없이
 * 시계를 앞으로 돌릴 수 있게.
 *
 * (작업 순서 5/7 — package-info.java 참고) TODO:
 * 1) 필드: 사용자 ID → 마지막 쓰기 시각을 담을 맵을 추가한다. 여러 요청 스레드가 동시에 넣고 읽는다(동시성 테스트가 있다).
 * 2) createOrder(): 쓰기 트랜잭션에서 저장한 뒤, 그 사용자의 마지막 쓰기 시각을 clock 기준으로 기록하고 id를
 * 반환한다.
 * 생각해볼 것: 이 방식에서는 기록 시점이 커밋 직전이든 직후든 결과가 거의 같다. 방안 ②에서는 왜 그렇지 않을까?
 * 3) getMyOrders(): 읽기 전용 트랜잭션 안에서,
 * - 그 사용자의 마지막 쓰기 시각 + 윈도우가 아직 안 지났으면 Master 강제 신호를 켠다(첫 조회 쿼리 전에).
 * - 기록이 없는 사용자(한 번도 안 쓴 사용자)는 그냥 Replica.
 * - 조회 후에는 성공/예외와 무관하게 신호를 정리한다.
 * 이 방식의 한계도 테스트로 박제되어 있다: 복제 지연이 윈도우보다 길면 주문이 다시 사라진다(휴리스틱이라서).
 */
public class TimeBasedReadYourWritesOrderService {

  private final OrderJdbcRepository orderJdbcRepository;
  private final Clock clock;
  private final Duration readYourWritesWindow;

  private final Map<Long, Instant> userWriteMap = new ConcurrentHashMap<>();

  public TimeBasedReadYourWritesOrderService(OrderJdbcRepository orderJdbcRepository, Clock clock,
      Duration readYourWritesWindow) {
    this.orderJdbcRepository = orderJdbcRepository;
    this.clock = clock;
    this.readYourWritesWindow = readYourWritesWindow;
  }

  @Transactional
  public Long createOrder(Long userId, String itemName) {
    Long orderId = orderJdbcRepository.save(userId, itemName);
    userWriteMap.put(userId, clock.instant());
    return orderId;
  }

  @Transactional(readOnly = true)
  public List<Order> getMyOrders(Long userId) {
    Instant lastWrite = userWriteMap.get(userId);

    try {
      // 한 번도 쓰지 않은 사용자는 기록이 없다(null). null 확인을 && 앞에 둬야 한다 —
      // &&는 왼쪽이 false면 오른쪽을 평가하지 않으므로, lastWrite.plus(...)가 null에서 호출되는 일(NPE)이 없다.
      if (lastWrite != null && clock.instant().isBefore(lastWrite.plus(readYourWritesWindow))) {
        ReplicationRoutingContext.forceMaster();
      }

      return orderJdbcRepository.findByUserId(userId);
    } finally {
      ReplicationRoutingContext.clear();
    }
  }
}
