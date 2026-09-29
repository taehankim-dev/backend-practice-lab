package com.dev.lab.scenario.paymentidempotency;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, Long> {

    // (작업 순서 2/5 — package-info.java 참고)
    // TODO: idempotencyKey로 기존 시도를 조회하는 메서드를 추가하세요.
    // 힌트: Spring Data JPA는 메서드 이름만으로 쿼리를 만들어줍니다 (find + By + 필드명 패턴).
    // 필드명과 메서드 이름 철자가 정확히 일치해야 하며, 안 맞으면 컴파일이 아니라
    // 앱/테스트 컨텍스트가 뜨는 시점에 예외로 깨집니다.
    Optional<PaymentAttempt> findByIdempotencyKey(String idempotencyKey);
}
