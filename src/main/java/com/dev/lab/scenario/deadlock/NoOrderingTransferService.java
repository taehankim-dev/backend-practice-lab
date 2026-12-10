package com.dev.lab.scenario.deadlock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * lab-notes/ScenarioBasedLearning/04_DB_Deadlock_Lock_Ordering.md 1장의
 * transfer()를 그대로 재현하는 미적용 버전.
 * 비관적 락으로 Lost Update는 막혀 있지만, 락을 "파라미터 순서대로" 잡기 때문에
 * A→B(A 먼저)와 B→A(B 먼저)가 겹치면 서로의 두 번째 락을 기다리는 순환 대기가 생긴다.
 *
 * (작업 순서 2/4 — package-info.java 참고) TODO: 아래 순서 그대로 구현하세요.
 * 1) AccountRepository에 추가한 락 조회 메서드로 from 계좌를 먼저 잠근다.
 * 2) 같은 메서드로 to 계좌를 잠근다.
 * 3) from에서 출금(Account.withdraw), to에 입금(Account.deposit)한다.
 * save()를 따로 호출할 필요가 있는지는 "이 메서드가 끝날 때 무슨 일이 일어나는지"를 떠올려 보고 판단하세요.
 * 주의: 락 순서를 정렬하거나 재시도를 넣으면 안 됩니다 — 문제를 "재현"하는 게 목적입니다.
 * 데드락 예외도 여기서 잡지 마세요. 테스트가 그 예외를 직접 받아서 검증합니다.
 */
@Service
public class NoOrderingTransferService {

    private final AccountRepository accountRepository;

    public NoOrderingTransferService(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    @Transactional
    public void transfer(Long fromAccountId, Long toAccountId, long amount) {
        Account fromAccount = accountRepository.findByIdWithLock(fromAccountId).orElseThrow();
        Account toAccount = accountRepository.findByIdWithLock(toAccountId).orElseThrow();

        fromAccount.withdraw(amount);
        toAccount.deposit(amount);
    }
}
