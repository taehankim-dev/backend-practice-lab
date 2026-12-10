package com.dev.lab.scenario.deadlock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * lab-notes/ScenarioBasedLearning/04_DB_Deadlock_Lock_Ordering.md 재현.
 *
 * 세 테스트 모두 "A→B 이체 TRANSFER_PAIRS건 + B→A 이체 TRANSFER_PAIRS건"을 동시에 출발시키는 같은 조건에서 돈다.
 *
 * @DataJpaTest의 기본 동작(테스트 메서드 전체를 한 트랜잭션으로 감싸고 롤백)을 NOT_SUPPORTED로 끈다 —
 * 그래야 워커 스레드마다 transfer()가 독립된 트랜잭션으로 열리고, DB 행 락을 두고 서로 경쟁한다.
 * application.yaml의 MySQL 방언 대신 application-test.yaml의 H2 방언을 쓰도록 test 프로필을 명시한다.
 *
 * H2(MVStore)도 InnoDB처럼 락 대기 그래프에서 순환을 감지하면 한쪽 트랜잭션을 희생시킨다
 * (SQLState 40001, "Deadlock detected. The current transaction was rolled back").
 * 그래서 MySQL 컨테이너 없이도 문서의 장애를 그대로 재현할 수 있다.
 */
@DataJpaTest
@ActiveProfiles("test")
@Import({NoOrderingTransferService.class, LockOrderingTransferService.class, DeadlockRetryTransferService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DeadlockScenarioTest {

    private static final long INITIAL_BALANCE = 1_000_000L;
    // 방향별 이체 건수. 100쌍처럼 과하게 몰면 방안 B(재시도)는 백오프가 있어도 상한을 넘겨 실패한다 —
    // 재시도는 "드문 데드락"을 받아내는 안전망이지, 상시 경합을 버티는 구조가 아니기 때문이다.
    private static final int TRANSFER_PAIRS = 10;
    // 두 방향의 금액을 다르게 둬야 from/to를 뒤바꿔 처리하는 버그가 최종 잔액에서 드러난다.
    private static final long A_TO_B_AMOUNT = 3L;
    private static final long B_TO_A_AMOUNT = 2L;

    private static final long EXPECTED_BALANCE_A = INITIAL_BALANCE - TRANSFER_PAIRS * A_TO_B_AMOUNT + TRANSFER_PAIRS * B_TO_A_AMOUNT;
    private static final long EXPECTED_BALANCE_B = INITIAL_BALANCE + TRANSFER_PAIRS * A_TO_B_AMOUNT - TRANSFER_PAIRS * B_TO_A_AMOUNT;

    @Autowired
    private AccountRepository accountRepository;
    @Autowired
    private NoOrderingTransferService noOrderingTransferService;
    @Autowired
    private LockOrderingTransferService lockOrderingTransferService;
    @Autowired
    private DeadlockRetryTransferService deadlockRetryTransferService;

    private Long accountAId;
    private Long accountBId;

    @BeforeEach
    void setUp() {
        accountAId = accountRepository.save(new Account(INITIAL_BALANCE)).getId();
        accountBId = accountRepository.save(new Account(INITIAL_BALANCE)).getId();
    }

    @AfterEach
    void tearDown() {
        accountRepository.deleteAll();
    }

    @Test
    void 락_순서를_정렬하지_않으면_반대_방향_이체가_겹칠_때_데드락이_발생한다() throws InterruptedException {
        AtomicInteger successCount = new AtomicInteger();
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();

        runConcurrently(bidirectionalTransfers((from, to, amount) -> {
            noOrderingTransferService.transfer(from, to, amount);
            successCount.incrementAndGet();
        }, failures));

        long balanceA = balanceOf(accountAId);
        long balanceB = balanceOf(accountBId);
        System.out.println("[NoOrderingTransferService] 성공: " + successCount.get() + " / 데드락으로 실패: " + failures.size()
                + " / A 잔액: " + balanceA + " / B 잔액: " + balanceB);
        failures.stream().findFirst().ifPresent(t -> System.out.println("  예외 타입: " + t.getClass().getName()));

        // A→B는 A를, B→A는 B를 먼저 잠근다. 둘 다 첫 락만 쥔 채 상대의 락을 기다리면 순환 대기 → 데드락.
        assertThat(failures).isNotEmpty();
        assertThat(failures).allSatisfy(failure -> assertThat(failure)
                .isInstanceOf(PessimisticLockingFailureException.class)
                .hasMessageContaining("Deadlock"));
        assertThat(successCount.get() + failures.size()).isEqualTo(TRANSFER_PAIRS * 2);

        // 데드락 희생자는 트랜잭션 전체가 롤백된다 — 출금만 되고 입금이 안 된 "반쪽 이체"는 남지 않는다.
        assertThat(balanceA + balanceB).isEqualTo(INITIAL_BALANCE * 2);
    }

    @Test
    void 계좌_ID_오름차순으로_락을_잡으면_데드락_없이_모든_이체가_성공한다() throws InterruptedException {
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();

        runConcurrently(bidirectionalTransfers(lockOrderingTransferService::transfer, failures));

        long balanceA = balanceOf(accountAId);
        long balanceB = balanceOf(accountBId);
        System.out.println("[LockOrderingTransferService] 실패: " + failures.size()
                + " / A 잔액: " + balanceA + " / B 잔액: " + balanceB);

        // 방향과 무관하게 모두 "작은 ID → 큰 ID" 순으로 잠그므로 순환 대기가 성립할 수 없다.
        assertThat(failures).isEmpty();
        assertThat(balanceA).isEqualTo(EXPECTED_BALANCE_A);
        assertThat(balanceB).isEqualTo(EXPECTED_BALANCE_B);
    }

    @Test
    void 데드락_재시도를_적용하면_데드락이_나도_모든_이체가_결국_성공한다() throws InterruptedException {
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        AtomicInteger maxAttemptsUsed = new AtomicInteger();

        runConcurrently(bidirectionalTransfers((from, to, amount) -> {
            int attempts = deadlockRetryTransferService.transfer(from, to, amount);
            maxAttemptsUsed.accumulateAndGet(attempts, Math::max);
        }, failures));

        long balanceA = balanceOf(accountAId);
        long balanceB = balanceOf(accountBId);
        System.out.println("[DeadlockRetryTransferService] 실패: " + failures.size()
                + " / 가장 많이 시도한 횟수: " + maxAttemptsUsed.get()
                + " / A 잔액: " + balanceA + " / B 잔액: " + balanceB);
        failures.stream().findFirst().ifPresent(t -> System.out.println("  첫 실패: " + t));

        // 락 순서는 여전히 뒤죽박죽이라 데드락 자체는 발생한다(= 1번에 끝나지 않은 이체가 있다).
        // 하지만 희생된 트랜잭션을 처음부터 다시 실행해 결국 모두 성공해야 한다.
        assertThat(maxAttemptsUsed.get()).isGreaterThan(1);
        assertThat(maxAttemptsUsed.get()).isLessThanOrEqualTo(DeadlockRetryTransferService.MAX_ATTEMPTS);
        assertThat(failures).isEmpty();
        assertThat(balanceA).isEqualTo(EXPECTED_BALANCE_A);
        assertThat(balanceB).isEqualTo(EXPECTED_BALANCE_B);
    }

    @FunctionalInterface
    private interface TransferCall {
        void transfer(Long fromAccountId, Long toAccountId, long amount);
    }

    // A→B, B→A를 번갈아 TRANSFER_PAIRS쌍 만든다. 예외는 삼키지 않고 failures에 모아 테스트가 검증한다.
    private List<Runnable> bidirectionalTransfers(TransferCall call, Queue<Throwable> failures) {
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < TRANSFER_PAIRS; i++) {
            tasks.add(captureFailure(() -> call.transfer(accountAId, accountBId, A_TO_B_AMOUNT), failures));
            tasks.add(captureFailure(() -> call.transfer(accountBId, accountAId, B_TO_A_AMOUNT), failures));
        }
        return tasks;
    }

    private Runnable captureFailure(Runnable task, Queue<Throwable> failures) {
        return () -> {
            try {
                task.run();
            } catch (Throwable t) {
                failures.add(t);
            }
        };
    }

    private long balanceOf(Long accountId) {
        return accountRepository.findById(accountId).orElseThrow().getBalance();
    }

    private void runConcurrently(List<Runnable> tasks) throws InterruptedException {
        int taskCount = tasks.size();
        ExecutorService executorService = Executors.newFixedThreadPool(taskCount);
        CountDownLatch readyLatch = new CountDownLatch(taskCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(taskCount);

        for (Runnable task : tasks) {
            executorService.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    task.run();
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
