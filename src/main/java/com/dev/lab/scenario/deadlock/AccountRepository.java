package com.dev.lab.scenario.deadlock;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface AccountRepository extends JpaRepository<Account, Long> {

    // (작업 순서 1/4 — package-info.java 참고)
    // TODO: 계좌 한 건을 "비관적 쓰기 락"을 건 채로 조회하는 메서드를 여기에 추가하세요.
    // 문서의 accountRepository.findByIdWithLock(id)에 해당하며, 세 서비스가 모두 이 이름으로 호출한다고
    // 가정합니다.
    //
    // 힌트 1) 실제로 나가야 하는 SQL은 "SELECT ... FROM account WHERE id = ? FOR UPDATE" 입니다.
    // Spring Data JPA에서 조회 메서드에 락 모드를 지정하는 애노테이션과, 그 애노테이션에 넘길
    // LockModeType 값 중 "다른 트랜잭션의 읽기-후-쓰기까지 막는" 것이 무엇인지 찾아보세요.
    // 힌트 2) findByIdWithLock은 Spring Data의 메서드 이름 규칙(findBy + 프로퍼티명)으로 해석되지 않습니다
    // ("WithLock"이라는 프로퍼티가 없으므로). 이 이름을 그대로 쓰려면 쿼리를 직접 지정해야 합니다.
    // 잘못 선언하면 컴파일은 되지만 테스트 컨텍스트 기동 단계에서 전체가 깨지니,
    // 실패하면 에러 메시지의 첫 Caused by부터 읽으세요.
    // 힌트 3) 반환 타입은 Account로 둬도, Optional<Account>로 둬도 됩니다. 어느 쪽이든 서비스에서
    // "계좌가 없을 때"를 어떻게 처리할지 일관되게 맞추세요.
    // 확인 방법) application-test.yaml에서 show-sql을 잠깐 true로 켜면 for update가 붙어 나가는지 직접 볼
    // 수 있습니다.

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select account from Account account where account.id = :id")
    Optional<Account> findByIdWithLock(Long id);
}
