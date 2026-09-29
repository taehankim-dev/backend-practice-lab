package com.dev.lab.scenario.paymentidempotency;

import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 실제 PG사를 대신하는 테스트용 가짜 클라이언트. 항상 즉시 승인에 성공한다고 가정한다 —
 * 이 시나리오의 초점은 네트워크 타이밍 자체가 아니라, 같은 idempotencyKey로 여러 번 호출됐을 때
 * 우리 서버가 PG를 실제로 몇 번 호출하는지이기 때문이다.
 */
@Component
public class FakePgClient {

    private final AtomicInteger approveCallCount = new AtomicInteger();
    private final ConcurrentHashMap<String, String> approvedTransactions = new ConcurrentHashMap<>();

    public String approve(String idempotencyKey, long amount) {
        approveCallCount.incrementAndGet();
        String transactionId = "TX-" + UUID.randomUUID();
        approvedTransactions.put(idempotencyKey, transactionId);
        return transactionId;
    }

    // 문서 방안 C(상태 조회 API)에 해당 — 주인이 죽어 PENDING이 남았을 때 실제 승인 여부를 확인하는 용도.
    public Optional<String> checkApprovedTransactionId(String idempotencyKey) {
        return Optional.ofNullable(approvedTransactions.get(idempotencyKey));
    }

    public int getApproveCallCount() {
        return approveCallCount.get();
    }

    // 테스트 메서드끼리 상태가 새지 않도록: @DataJpaTest는 스프링 컨텍스트를 재사용하므로
    // 이 빈도 테스트 클래스 전체에서 하나만 살아있다. 매 테스트 시작 전에 반드시 리셋한다.
    public void reset() {
        approveCallCount.set(0);
        approvedTransactions.clear();
    }
}
