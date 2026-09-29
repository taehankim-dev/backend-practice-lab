package com.dev.lab.scenario.paymentidempotency;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @DataJpaTest는 기본적으로 메서드 전체를 하나의 트랜잭션으로 감싸고 끝나면 롤백한다.
 * 워커 스레드들이 각자 여는 트랜잭션이 서로의 커밋을 보게 하려면 이 롤백 동작을 꺼야 하므로
 * NOT_SUPPORTED를 쓴다. (com.dev.lab.scenario.lostupdate.LostUpdateScenarioTest와 동일한 패턴)
 *
 * application.yaml(기본 프로필)의 MySQL 방언이 내장 H2 스키마 생성을 깨뜨리므로,
 * application-test.yaml의 H2 방언을 쓰도록 test 프로필을 명시한다.
 */
@DataJpaTest
@ActiveProfiles("test")
@Import({NoIdempotencyPaymentService.class, IdempotentPaymentService.class,
        PaymentAttemptRegistrar.class, FakePgClient.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PaymentIdempotencyScenarioTest {

    private static final int RETRY_COUNT = 50; // 사용자가 재시도 버튼을 연타하는 상황을 재현
    private static final long AMOUNT = 10_000L;

    @Autowired
    private PaymentAttemptRepository paymentAttemptRepository;
    @Autowired
    private UnprotectedPaymentAttemptRepository unprotectedPaymentAttemptRepository;
    @Autowired
    private NoIdempotencyPaymentService noIdempotencyPaymentService;
    @Autowired
    private IdempotentPaymentService idempotentPaymentService;
    @Autowired
    private FakePgClient fakePgClient;

    @AfterEach
    void tearDown() {
        paymentAttemptRepository.deleteAll();
        unprotectedPaymentAttemptRepository.deleteAll();
        fakePgClient.reset();
    }

    @Test
    void 멱등성_보호_없이_동시에_재시도하면_PG_승인이_중복으로_발생한다() throws InterruptedException {
        String idempotencyKey = UUID.randomUUID().toString();

        runConcurrently(RETRY_COUNT, () -> noIdempotencyPaymentService.pay(idempotencyKey, AMOUNT));

        System.out.println("[NoIdempotencyPaymentService] PG 승인 호출 횟수: " + fakePgClient.getApproveCallCount());

        // 조회와 저장 사이의 시간차 때문에 여러 스레드가 "기존 기록 없음"으로 판단해 각자 PG를 호출한다.
        assertThat(fakePgClient.getApproveCallCount()).isGreaterThan(1);
    }

    @Test
    void UNIQUE_제약_INSERT_선점으로_동시에_재시도해도_PG_승인은_한_번만_발생한다() throws InterruptedException {
        String idempotencyKey = UUID.randomUUID().toString();

        runConcurrently(RETRY_COUNT, () -> idempotentPaymentService.pay(idempotencyKey, AMOUNT));

        System.out.println("[IdempotentPaymentService] PG 승인 호출 횟수: " + fakePgClient.getApproveCallCount());

        // 50번의 동시 재시도 중 단 하나만 "주인"이 되어 PG를 호출해야 한다.
        assertThat(fakePgClient.getApproveCallCount()).isEqualTo(1);
    }

    @Test
    void PENDING_row가_TTL을_초과하면_PG_상태_조회로_진실을_확인해_재조정한다() {
        String idempotencyKey = UUID.randomUUID().toString();

        // 주인 인스턴스가 응답을 받기 전에 죽어버린 상황을 재현한다: PG는 실제로 승인을 완료했지만
        // 우리 DB에는 오래된 PENDING row만 남아있는 상태를 직접 만든다 (Thread.sleep 없이).
        String realTransactionId = fakePgClient.approve(idempotencyKey, AMOUNT);
        PaymentAttempt staleAttempt = new PaymentAttempt(idempotencyKey, LocalDateTime.now().minusMinutes(10));
        paymentAttemptRepository.save(staleAttempt);

        PaymentResult result = idempotentPaymentService.pay(idempotencyKey, AMOUNT);

        System.out.println("[IdempotentPaymentService] TTL 초과 재조정 결과: " + result);

        assertThat(result.status()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(result.transactionId()).isEqualTo(realTransactionId);
        // 이미 실제로 승인됐던 기록이므로, 재조정 과정에서 PG 승인 API를 또 호출하면 안 된다.
        assertThat(fakePgClient.getApproveCallCount()).isEqualTo(1);
    }

    @Test
    void PENDING_row가_TTL을_초과했는데_PG에도_기록이_없으면_FAILED로_확정한다() {
        String idempotencyKey = UUID.randomUUID().toString();

        // 주인 인스턴스가 PG 호출조차 하기 전에 죽어버린 상황을 재현한다: PG사에는 이 키로 승인된
        // 기록이 전혀 없는 채로(fakePgClient.approve를 아예 호출하지 않음), 우리 DB에만 오래된
        // PENDING row가 남아있다.
        PaymentAttempt staleAttempt = new PaymentAttempt(idempotencyKey, LocalDateTime.now().minusMinutes(10));
        paymentAttemptRepository.save(staleAttempt);

        PaymentResult result = idempotentPaymentService.pay(idempotencyKey, AMOUNT);

        System.out.println("[IdempotentPaymentService] TTL 초과 + PG 기록 없음 결과: " + result);

        assertThat(result.status()).isEqualTo(PaymentAttemptStatus.FAILED);
        assertThat(result.transactionId()).isNull();
        // PG에 기록이 없음을 확인했을 뿐, 이 메서드가 PG를 새로 호출하며 재시도하지는 않는다.
        assertThat(fakePgClient.getApproveCallCount()).isZero();

        PaymentAttemptStatus persistedStatus = paymentAttemptRepository.findByIdempotencyKey(idempotencyKey)
                .orElseThrow()
                .getStatus();
        assertThat(persistedStatus).isEqualTo(PaymentAttemptStatus.FAILED);
    }

    private void runConcurrently(int taskCount, Runnable task) throws InterruptedException {
        ExecutorService executorService = Executors.newFixedThreadPool(taskCount);
        CountDownLatch readyLatch = new CountDownLatch(taskCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(taskCount);

        for (int i = 0; i < taskCount; i++) {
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
