package com.dev.lab.scenario.paymentidempotency;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

// PaymentAttempt와 달리 idempotencyKey에 유니크 제약을 걸지 않은 엔티티.
// NoIdempotencyPaymentService 전용 — 미적용 버전이 재현하려는 이중 승인이 DB 제약으로
// 가려지지 않도록, 해결책(PaymentAttempt/Registrar)과 테이블 자체를 분리한다.
// (com.dev.lab.db.ProductStock vs OptimisticProductStock과 같은 전례)
@Entity
public class UnprotectedPaymentAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    private PaymentAttemptStatus status;

    private String transactionId;

    protected UnprotectedPaymentAttempt() {
    }

    public UnprotectedPaymentAttempt(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
        this.status = PaymentAttemptStatus.PENDING;
    }

    public void markPaid(String transactionId) {
        this.status = PaymentAttemptStatus.PAID;
        this.transactionId = transactionId;
    }

    public void markFailed() {
        this.status = PaymentAttemptStatus.FAILED;
    }

    public Long getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public PaymentAttemptStatus getStatus() {
        return status;
    }

    public String getTransactionId() {
        return transactionId;
    }
}
