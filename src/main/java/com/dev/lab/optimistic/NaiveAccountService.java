package com.dev.lab.optimistic;

/**
 * 읽기와 쓰기 사이에 처리 시간(다른 트랜잭션이 끼어들 여지)이 있는 흐름을 흉내낸다.
 * 버전 체크 없이 읽은 값 기준으로 그대로 덮어써서, 그 사이 다른 트랜잭션이 반영한 변경을 잃어버릴 수 있다(Lost Update).
 */
public class NaiveAccountService {

    public void deposit(Account account, long amount, long processingDelayMillis) {
        long currentBalance = account.getBalance();

        sleep(processingDelayMillis);

        account.setBalance(currentBalance + amount);
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
