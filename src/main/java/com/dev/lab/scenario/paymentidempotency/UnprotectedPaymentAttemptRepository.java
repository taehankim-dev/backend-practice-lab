package com.dev.lab.scenario.paymentidempotency;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UnprotectedPaymentAttemptRepository extends JpaRepository<UnprotectedPaymentAttempt, Long> {

    Optional<UnprotectedPaymentAttempt> findByIdempotencyKey(String idempotencyKey);
}
