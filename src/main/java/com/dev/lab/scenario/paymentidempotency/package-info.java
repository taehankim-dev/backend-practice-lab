/**
 * lab-notes/ScenarioBasedLearning/02_Payment_Timeout_Idempotency.md 재현.
 * 외부 PG사 타임아웃 발생 시 "무작정 재시도"가 왜 이중 승인으로 이어지는지(Check-Then-Act)를
 * 재현하고, 문서 4장의 해결책 — 멱등키를 유니크 제약 기반 INSERT 선점으로 직접 구현하고,
 * 주인이 죽어 PENDING이 TTL을 넘기면 PG 상태 조회로 재조정하는 것 — 을 코드로 증명한다.
 *
 * 테이블이 두 개로 분리되어 있다: UnprotectedPaymentAttempt(유니크 제약 없음, 미적용
 * 버전 전용)와 PaymentAttempt(유니크 제약 있음, 해결책 전용). 둘을 같은 테이블로 공유하면
 * 해결책이 건 DB 제약이 미적용 버전의 이중 승인 재현까지 막아버려서 문제 자체가 재현되지
 * 않기 때문이다 (com.dev.lab.db의 ProductStock/OptimisticProductStock 분리와 같은 이유).
 *
 * 작업 순서 (이 순서대로 진행하세요):
 *   1. PaymentAttempt — idempotencyKey 컬럼에 유니크 제약을 건다.
 *   2. PaymentAttemptRepository — idempotencyKey로 조회하는 메서드를 추가한다.
 *   3. NoIdempotencyPaymentService.pay() — 문제를 재현하는 미적용 버전부터 작성한다
 *      (UnprotectedPaymentAttemptRepository를 사용한다).
 *   4. PaymentAttemptRegistrar.tryRegister() — REQUIRES_NEW로 격리된 "선점 시도"를 구현한다.
 *   5. IdempotentPaymentService.pay() — Registrar + Repository + FakePgClient를 조합해
 *      문서 4.1~4.3 로직을 완성한다.
 *   6. ./gradlew test --tests "com.dev.lab.scenario.paymentidempotency.*" 로 세 테스트가
 *      모두 GREEN인지 확인한다.
 */
package com.dev.lab.scenario.paymentidempotency;
