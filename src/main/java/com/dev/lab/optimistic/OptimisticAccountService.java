package com.dev.lab.optimistic;

/**
 * 읽은 시점의 version을 들고 있다가, 커밋 직전 현재 version과 비교한다.
 * 그 사이 다른 트랜잭션이 먼저 커밋해 version이 바뀌었다면 OptimisticLockException을 던지고,
 * depositWithRetry()가 최신 상태를 다시 읽어 재시도한다.
 * 락은 "비교 후 반영" 순간에만 잠깐 걸려, 처리 시간 내내 자원을 점유하는 비관적 락보다 대기 비용이 적다.
 */
public class OptimisticAccountService {

    private static final int MAX_RETRY = 10;

    public synchronized void commit(Account account, long amount, int expectedVersion) {
        if (account.getVersion() != expectedVersion) {
            throw new OptimisticLockException(
                    "버전 불일치: expected=" + expectedVersion + ", actual=" + account.getVersion());
        }
        account.setBalance(account.getBalance() + amount);
        account.incrementVersion();
    }

    public void depositWithRetry(Account account, long amount, long processingDelayMillis) {
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            int expectedVersion = account.getVersion();

            sleep(processingDelayMillis);

            try {
                commit(account, amount, expectedVersion);
                return;
            } catch (OptimisticLockException e) {
                // 충돌 발생 -> 최신 버전으로 재시도
            }
        }
        throw new IllegalStateException("최대 재시도 횟수를 초과했습니다.");
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
