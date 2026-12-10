package com.dev.lab.scenario.deadlock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * lab-notes/ScenarioBasedLearning/04_DB_Deadlock_Lock_Ordering.md 3장 방안 A (Lock
 * Ordering).
 * 이체 방향(from/to)과 무관하게 항상 같은 전역 기준(계좌 ID 오름차순)으로 락을 잡아,
 * 순환 대기가 성립할 조건 자체를 없앤다.
 *
 * (작업 순서 3/4 — package-info.java 참고) TODO: 아래 순서 그대로 구현하세요.
 * 1) fromAccountId와 toAccountId 중 "먼저 잠글 ID"와 "나중에 잠글 ID"를 정한다.
 * from/to 중 무엇이 먼저 오든 같은 결과가 나와야 한다.
 * 2) 정한 순서대로 두 계좌를 잠근다. (NoOrderingTransferService와 다른 건 이 순서뿐이다)
 * 3) 잠근 두 객체 중 어느 쪽이 from이고 어느 쪽이 to인지 ID로 되찾은 뒤, 출금/입금한다.
 * 흔한 실수: "먼저 잠근 쪽 = 출금 계좌"로 착각하는 것. 락 순서(기술 규칙)와 실행 순서(비즈니스 규칙)는
 * 서로 다른 층위다(문서 3장 "참고" 절). 테스트는 두 방향의 금액을 다르게 둬서 이 실수를 최종 잔액으로 잡아낸다.
 * 생각해볼 것: 같은 계좌로의 자기 이체(from == to)가 들어오면 어떻게 될까? (테스트 범위 밖, 정리용 질문)
 */
@Service
public class LockOrderingTransferService {

    private final AccountRepository accountRepository;

    public LockOrderingTransferService(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    @Transactional
    public void transfer(Long fromAccountId, Long toAccountId, long amount) {
        if (fromAccountId.equals(toAccountId)) {
            throw new IllegalArgumentException("동일한 계좌입니다.");
        }

        Long firstLockId = Math.min(fromAccountId, toAccountId);
        Long secondLockId = Math.max(fromAccountId, toAccountId);

        Account first = accountRepository.findByIdWithLock(firstLockId).orElseThrow();
        Account second = accountRepository.findByIdWithLock(secondLockId).orElseThrow();

        if (fromAccountId.equals(firstLockId)) {
            first.withdraw(amount);
            second.deposit(amount);
        } else {
            second.withdraw(amount);
            first.deposit(amount);
        }
    }
}
