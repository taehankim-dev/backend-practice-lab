package com.dev.lab.scenario.paymentidempotency;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * lab-notes 02번 문서의 "틀리기 쉬운 해법"을 그대로 재현한 미적용 버전 (문서 4.1).
 * "idempotencyKey로 기존 기록 조회 -> 없으면 생성 -> PG 호출" 순서가 시나리오 1(Lost Update)과
 * 똑같은 Check-Then-Act 패턴이라, 두 스레드가 같은 키로 동시에 들어오면 둘 다 "기록 없음"으로
 * 판단해 PG 승인 요청을 각자 보낼 수 있다(이중 승인).
 *
 * (작업 순서 3/5 — package-info.java 참고) TODO:
 * 1) idempotencyKey로 기존 PaymentAttempt를 조회한다.
 * 2) 있으면 그 row의 상태를 그대로 PaymentResult로 만들어 반환한다 (PG 재호출 없이).
 * 3) 없으면 새 PaymentAttempt(PENDING)를 저장한다.
 * 4) pgClient.approve(...)를 호출하고, 성공하면 markPaid 후 저장하고
 * PaymentResult(PAID, transactionId)를 반환한다.
 * 주의: 1)~3) 사이에 락을 걸거나 재조회를 추가하면 안 됩니다 — 문제를 "재현"하는 게 목적입니다.
 */
@Service
public class NoIdempotencyPaymentService {

    private final UnprotectedPaymentAttemptRepository paymentAttemptRepository;
    private final FakePgClient pgClient;

    public NoIdempotencyPaymentService(UnprotectedPaymentAttemptRepository paymentAttemptRepository, FakePgClient pgClient) {
        this.paymentAttemptRepository = paymentAttemptRepository;
        this.pgClient = pgClient;
    }

    @Transactional
    public PaymentResult pay(String idempotencyKey, long amount) {
        Optional<UnprotectedPaymentAttempt> paymentAttempt = paymentAttemptRepository.findByIdempotencyKey(idempotencyKey);

        if (paymentAttempt.isPresent()) {
            return new PaymentResult(paymentAttempt.get().getStatus(), paymentAttempt.get().getTransactionId());
        } else {

            UnprotectedPaymentAttempt newPaymentAttempt = new UnprotectedPaymentAttempt(idempotencyKey);

            UnprotectedPaymentAttempt savedPaymentAttempt = paymentAttemptRepository.save(newPaymentAttempt);

            String transactionId = pgClient.approve(idempotencyKey, amount);

            try {
                savedPaymentAttempt.markPaid(transactionId);
                paymentAttemptRepository.save(savedPaymentAttempt);
            } catch (Exception e) {
                savedPaymentAttempt.markFailed();
                paymentAttemptRepository.save(savedPaymentAttempt);
                throw new RuntimeException(e);
            }

            return new PaymentResult(savedPaymentAttempt.getStatus(), savedPaymentAttempt.getTransactionId());
        }
    }
}
