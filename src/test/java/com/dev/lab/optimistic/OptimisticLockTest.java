package com.dev.lab.optimistic;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OptimisticLockTest {

    @Test
    void 버전_체크_없이_동시에_수정하면_Lost_Update가_발생한다() throws InterruptedException {
        Account account = new Account(1_000);
        NaiveAccountService service = new NaiveAccountService();

        // 먼저 읽고 늦게 쓰는 트랜잭션과, 늦게 읽고 먼저 쓰는 트랜잭션이 겹치도록 지연 시간을 다르게 준다.
        runTwoTransactionsConcurrently(
                () -> service.deposit(account, 100, 300),
                () -> service.deposit(account, 200, 50)
        );

        long expected = 1_000 + 100 + 200;
        long actual = account.getBalance();

        System.out.println("[NaiveAccountService] 기대값: " + expected + " / 실제값: " + actual
                + " / 유실된 금액: " + (expected - actual));

        // 나중에 커밋하는 트랜잭션이 먼저 반영된 변경을 덮어써 입금 하나가 사라진다.
        assertThat(actual).isLessThan(expected);
    }

    @Test
    void 읽은_버전과_현재_버전이_다르면_OptimisticLockException이_발생한다() {
        Account account = new Account(1_000);
        OptimisticAccountService service = new OptimisticAccountService();

        account.incrementVersion(); // 다른 트랜잭션이 이미 커밋해 버전이 0 -> 1로 바뀐 상황을 흉내낸다.

        assertThatThrownBy(() -> service.commit(account, 100, 0))
                .isInstanceOf(OptimisticLockException.class);
    }

    @Test
    void 버전_충돌_시_재시도로_두_트랜잭션_모두_최종_반영된다() throws InterruptedException {
        Account account = new Account(1_000);
        OptimisticAccountService service = new OptimisticAccountService();

        runTwoTransactionsConcurrently(
                () -> service.depositWithRetry(account, 100, 300),
                () -> service.depositWithRetry(account, 200, 50)
        );

        long expected = 1_000 + 100 + 200;
        long actual = account.getBalance();

        System.out.println("[OptimisticAccountService] 기대값: " + expected + " / 실제값: " + actual
                + " / 최종 버전: " + account.getVersion());

        assertThat(actual).isEqualTo(expected);
        assertThat(account.getVersion()).isEqualTo(2);
    }

    private void runTwoTransactionsConcurrently(Runnable transactionA, Runnable transactionB)
            throws InterruptedException {
        ExecutorService executorService = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);

        for (Runnable transaction : new Runnable[]{transactionA, transactionB}) {
            executorService.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    transaction.run();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await();
        startLatch.countDown();
        doneLatch.await();
        executorService.shutdown();
    }
}
