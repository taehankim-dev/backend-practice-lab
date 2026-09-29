package com.dev.lab.scenario.paymentidempotency;

public record PaymentResult(PaymentAttemptStatus status, String transactionId) {
}
