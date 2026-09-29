package com.dev.lab.scenario.paymentidempotency;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Optional;

/**
 * lab-notes 02번 문서 4.1~4.3을 조합한 해결책. NoIdempotencyPaymentService가 재현한
 * Check-Then-Act 경쟁을, "조회 대신 INSERT를 먼저 시도"하는 DB 유니크 제약 기반 판정으로 해결한다.
 *
 * (작업 순서 5/5 — package-info.java 참고) TODO:
 * 1) paymentAttemptRegistrar.tryRegister(idempotencyKey)를 호출한다.
 * 2) 성공(Optional에 값이 있음)하면 이 요청이 "주인"이다 -> pgClient.approve(...) 호출 ->
 * markPaid 후 저장 -> PaymentResult(PAID, transactionId) 반환.
 * 3) 실패(Optional이 비어있음)하면 이미 다른 요청이 선점한 것이다 -> paymentAttemptRepository로
 * 기존 row를 조회한다.
 * 4) 기존 row가 PAID면 그 결과를 그대로 반환한다 (PG 재호출 없이).
 * 5) 기존 row가 PENDING이고 아직 TTL(PENDING_TTL) 이내면, PaymentResult(PENDING, null)처럼
 * "처리 중" 상태를 그대로 반환한다.
 * 6) 기존 row가 PENDING인데 TTL을 초과했으면(PaymentAttempt.isPendingLongerThan 사용),
 * 주인이 죽은 것으로 간주하고 pgClient.checkApprovedTransactionId(...)로 실제 승인 여부를
 * 확인한다. 값이 있으면 그 row를 markPaid로 갱신 후 반환하고, 없으면 markFailed로 갱신한
 * 뒤 이 메서드를 처음부터 다시 시도한다(재귀 호출 등으로 재시도를 허용).
 */
@Service
public class IdempotentPaymentService {

    private static final Duration PENDING_TTL = Duration.ofSeconds(5);

    private final PaymentAttemptRegistrar paymentAttemptRegistrar;
    private final PaymentAttemptRepository paymentAttemptRepository;
    private final FakePgClient pgClient;

    public IdempotentPaymentService(PaymentAttemptRegistrar paymentAttemptRegistrar,
            PaymentAttemptRepository paymentAttemptRepository,
            FakePgClient pgClient) {
        this.paymentAttemptRegistrar = paymentAttemptRegistrar;
        this.paymentAttemptRepository = paymentAttemptRepository;
        this.pgClient = pgClient;
    }

    @Transactional
    public PaymentResult pay(String idempotencyKey, long amount) {
        try {
            PaymentAttempt paymentAttempt = paymentAttemptRegistrar.tryRegister(idempotencyKey);
            String transactionId = pgClient.approve(idempotencyKey, amount);
            try {
                paymentAttempt.markPaid(transactionId);
                paymentAttemptRepository.save(paymentAttempt);
                return new PaymentResult(PaymentAttemptStatus.PAID, transactionId);
            } catch (Exception e) {
                paymentAttempt.markFailed();
                paymentAttemptRepository.save(paymentAttempt);
                return new PaymentResult(PaymentAttemptStatus.FAILED, null);
            }
        } catch (DataIntegrityViolationException e) {
            Optional<PaymentAttempt> alreadyExist = paymentAttemptRepository.findByIdempotencyKey(idempotencyKey);
            if (alreadyExist.isPresent()) {
                if (alreadyExist.get().getStatus() == PaymentAttemptStatus.PAID) {
                    return new PaymentResult(PaymentAttemptStatus.PAID, alreadyExist.get().getTransactionId());
                } else if (alreadyExist.get().getStatus() == PaymentAttemptStatus.PENDING) {
                    if (!alreadyExist.get().isPendingLongerThan(PENDING_TTL)) {
                        return new PaymentResult(PaymentAttemptStatus.PENDING, null);
                    } else {
                        Optional<String> transactionId = pgClient.checkApprovedTransactionId(idempotencyKey);
                        if (transactionId.isPresent()) {
                            alreadyExist.get().markPaid(transactionId.get());
                            paymentAttemptRepository.save(alreadyExist.get());
                            return new PaymentResult(PaymentAttemptStatus.PAID, transactionId.get());
                        } else {
                            alreadyExist.get().markFailed();
                            paymentAttemptRepository.save(alreadyExist.get());
                            return new PaymentResult(PaymentAttemptStatus.FAILED, null);
                        }
                    }
                } else {
                    return new PaymentResult(PaymentAttemptStatus.FAILED, null);
                }
            } else {
                return new PaymentResult(PaymentAttemptStatus.FAILED, null);
            }
        }

    }
}
