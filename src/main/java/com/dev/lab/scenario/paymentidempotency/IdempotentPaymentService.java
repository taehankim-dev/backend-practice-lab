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
        // tryRegister()가 REQUIRES_NEW로 자신만의 트랜잭션에서 INSERT를 시도하는데, 유니크 제약을
        // 위반하면 그 순간 Hibernate가 그 트랜잭션을 내부적으로 rollback-only로 표시해버린다.
        // PaymentAttemptRegistrar 안에서 DataIntegrityViolationException을 잡고 정상 반환해도
        // 이 표시는 지워지지 않아서, 메서드가 예외 없이 끝나는 순간 Spring이 커밋을 시도하다가
        // "이미 rollback-only인데 커밋하려 했다"며 UnexpectedRollbackException을 던진다.
        // 그래서 예외를 tryRegister() 안에서 삼키지 않고 이 바깥(호출자인 pay())까지 전파시켜야
        // Spring이 그 트랜잭션을 커밋 대신 정상적으로 롤백 처리한다 — try가 tryRegister() 호출까지
        // 감싸야 하는 이유이자, catch가 이 서비스(pay()) 쪽에 있어야 하는 이유다.
        try {
            // 주인 성공
            PaymentAttempt paymentAttempt = paymentAttemptRegistrar.tryRegister(idempotencyKey);
            String transactionId = pgClient.approve(idempotencyKey, amount);
            // approve()가 성공한 시점엔 PG사에 이미 실제로 승인/청구가 끝난 상태다. 그 뒤 markPaid
            // 기록(save)이 실패해도 "결제가 실패했다"는 뜻이 아니라 "결제는 됐는데 우리 DB 기록만
            // 실패했다"는 뜻이므로, 여기서 markFailed로 덮으면 안 된다 — 나중에 같은 키로 재시도가
            // 들어왔을 때 FAILED를 보고 PG를 다시 호출하면 실제 이중 승인이 된다. 그냥 예외를
            // 전파시켜 이 트랜잭션만 롤백하면, tryRegister()가 이미 커밋해둔 PENDING row가 그대로
            // 남아있으니 TTL 초과 후 위 catch의 PG 상태 조회 경로가 올바르게 복구해준다.
            paymentAttempt.markPaid(transactionId);
            paymentAttemptRepository.save(paymentAttempt);
            return new PaymentResult(PaymentAttemptStatus.PAID, transactionId);
        } catch (DataIntegrityViolationException e) {
            // 선점당한 패자 — 이미 누군가(어쩌면 나 자신의 이전 재시도)가 이 키를 등록해뒀다.
            Optional<PaymentAttempt> alreadyExist = paymentAttemptRepository.findByIdempotencyKey(idempotencyKey);
            if (alreadyExist.isPresent()) {
                if (alreadyExist.get().getStatus() == PaymentAttemptStatus.PAID) {
                    // 주인이 이미 결제를 끝내고 PAID로 기록해뒀다 -> PG를 다시 부르지 않고 그 결과를 그대로 돌려준다.
                    return new PaymentResult(PaymentAttemptStatus.PAID, alreadyExist.get().getTransactionId());
                } else if (alreadyExist.get().getStatus() == PaymentAttemptStatus.PENDING) {
                    if (!alreadyExist.get().isPendingLongerThan(PENDING_TTL)) {
                        // 주인이 아직 TTL 이내다 -> 살아서 처리 중일 가능성이 높으니, PG를 또 부르지
                        // 않고 "처리 중이니 기다려달라"는 상태만 알려준다.
                        return new PaymentResult(PaymentAttemptStatus.PENDING, null);
                    } else {
                        // 주인이 TTL을 넘겨도 안 끝났다 -> 응답을 못 받고 죽었을 가능성이 있으므로,
                        // 우리 DB 상태만 믿지 말고 PG사에 진실을 직접 확인한다.
                        Optional<String> transactionId = pgClient.checkApprovedTransactionId(idempotencyKey);
                        if (transactionId.isPresent()) {
                            // PG는 실제로 승인을 완료했었다 -> 우리 기록을 PAID로 재조정한다.
                            alreadyExist.get().markPaid(transactionId.get());
                            paymentAttemptRepository.save(alreadyExist.get());
                            return new PaymentResult(PaymentAttemptStatus.PAID, transactionId.get());
                        } else {
                            // PG에도 승인 기록이 없다 -> 이번 시도는 진짜로 실패한 것으로 확정한다.
                            // 여기서 재귀 재시도를 하지 않는 이유: 이 row가 삭제되지 않고 FAILED로만
                            // 바뀌므로, 곧바로 다시 tryRegister()를 불러도 같은 유니크 제약에 걸려
                            // 이 catch로 되돌아올 뿐 PG를 다시 부르지 못한다. 재시도는 호출자(클라이언트)
                            // 의 새 요청 몫으로 남겨둔다.
                            alreadyExist.get().markFailed();
                            paymentAttemptRepository.save(alreadyExist.get());
                            return new PaymentResult(PaymentAttemptStatus.FAILED, null);
                        }
                    }
                } else {
                    // 이전 시도가 이미 FAILED로 확정된 row다 -> 위와 같은 이유로 여기서도 그대로
                    // FAILED를 반환하고, 재시도 여부는 호출자에게 맡긴다.
                    return new PaymentResult(PaymentAttemptStatus.FAILED, null);
                }
            } else {
                // 유니크 제약 위반은 났는데 조회해도 row가 없는, 이론상 있을 수 없는 경우
                // (위반이 났다는 건 그 키의 row가 이미 커밋돼 있다는 뜻이므로). 그래도 방어적으로
                // FAILED를 반환해 호출자가 무한정 대기하지 않게 한다.
                return new PaymentResult(PaymentAttemptStatus.FAILED, null);
            }
        }

    }
}
