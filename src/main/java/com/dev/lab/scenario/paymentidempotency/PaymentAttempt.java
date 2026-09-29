package com.dev.lab.scenario.paymentidempotency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import java.time.Duration;
import java.time.LocalDateTime;

@Entity
public class PaymentAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // (작업 순서 1/5 — package-info.java 참고)
    // TODO: 이 컬럼에 유니크 제약을 걸어야 한다 (lab-notes 02번 문서 4.1 "올바른 해법" 참고).
    // 힌트: JPA 컬럼 매핑 애노테이션 중 유니크 제약을 지정하는 속성을 찾아보세요.
    @Column(unique = true)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    private PaymentAttemptStatus status;

    private String transactionId;

    private LocalDateTime createdAt;

    protected PaymentAttempt() {
    }

    public PaymentAttempt(String idempotencyKey) {
        this(idempotencyKey, LocalDateTime.now());
    }

    // 테스트에서 "오래 전에 생성된 PENDING row"를 직접 재현할 수 있도록 생성 시각을 주입받는 생성자.
    public PaymentAttempt(String idempotencyKey, LocalDateTime createdAt) {
        this.idempotencyKey = idempotencyKey;
        this.status = PaymentAttemptStatus.PENDING;
        this.createdAt = createdAt;
    }

    public void markPaid(String transactionId) {
        this.status = PaymentAttemptStatus.PAID;
        this.transactionId = transactionId;
    }

    public void markFailed() {
        this.status = PaymentAttemptStatus.FAILED;
    }

    public boolean isPendingLongerThan(Duration ttl) {
        return status == PaymentAttemptStatus.PENDING && createdAt.isBefore(LocalDateTime.now().minus(ttl));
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

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
