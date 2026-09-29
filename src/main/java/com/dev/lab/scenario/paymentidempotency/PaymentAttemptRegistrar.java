package com.dev.lab.scenario.paymentidempotency;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * lab-notes 02번 문서 4.1 "올바른 해법" — 조회 대신 곧바로 INSERT를 시도해, 성공/실패로
 * "이 요청이 주인인지 아닌지"를 DB의 유니크 제약에 판정하게 한다.
 *
 * 이 메서드를 별도 빈으로 분리하고 REQUIRES_NEW를 쓰는 이유:
 * 1) 유니크 제약 위반(DataIntegrityViolationException)이 발생하면 그 트랜잭션의 영속성
 * 컨텍스트는 더 이상 안전하게 쓸 수 없다고 보는 게 안전하다 — 같은 트랜잭션에서 계속
 * 다른 쿼리를 이어가면 예기치 않게 깨질 수 있다. 그래서 성공하든 실패하든 이 시도 자체를
 * 독립된 트랜잭션으로 커밋/롤백하고, 호출하는 쪽은 그 결과만 보고 새 트랜잭션에서 이어간다.
 * 2) 만약 이 메서드를 IdempotentPaymentService 안에 두고 `this.tryRegister(...)`로 호출하면,
 * Spring의 프록시 기반 AOP는 이런 자기 자신 호출에는 적용되지 않아
 * 
 * @Transactional(REQUIRES_NEW)가 조용히 무시된다(자기 호출 프록시 우회 문제). 그래서
 *                               반드시 별도 빈으로 분리해서 다른 빈이 주입받아 호출해야 한다.
 *
 *                               (작업 순서 4/5 — package-info.java 참고)
 *                               TODO: idempotencyKey로 새
 *                               PaymentAttempt(PENDING)를 저장 시도하세요.
 *                               - 성공하면 저장된 PaymentAttempt를 담은 Optional을 반환한다.
 *                               - DataIntegrityViolationException이 발생하면(유니크 제약
 *                               위반) Optional.empty()를 반환한다.
 */
@Component
public class PaymentAttemptRegistrar {

    private final PaymentAttemptRepository paymentAttemptRepository;

    public PaymentAttemptRegistrar(PaymentAttemptRepository paymentAttemptRepository) {
        this.paymentAttemptRepository = paymentAttemptRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PaymentAttempt tryRegister(String idempotencyKey) {
        PaymentAttempt newPaymentAttempt = new PaymentAttempt(idempotencyKey, LocalDateTime.now());
        return paymentAttemptRepository.save(newPaymentAttempt);
    }
}
