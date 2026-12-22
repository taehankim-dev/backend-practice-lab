package com.dev.lab.scenario.replicalag;

import org.h2.Driver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * lab-notes/ScenarioBasedLearning/05_Read_Replica_Lag.md 재현.
 *
 * Spring Boot 자동 설정(@SpringBootTest, @DataJpaTest)을 쓰지 않는다 — 둘 다 DataSource를 하나로 가정하거나
 * 내장 DB 하나로 갈아끼워서 Master/Replica 라우팅 구조를 지워버린다. 대신 테스트마다 아래 ReplicaLagTestConfig로
 * 작은 컨텍스트를 직접 띄운다. 매 테스트가 이름이 다른 H2 두 개(Master/Replica)를 새로 받으므로 테스트 간 데이터가 섞이지 않는다.
 *
 * "어느 DB에서 읽었는가"는 결과 데이터만으로는 애매할 수 있어서, Master/Replica 원본 DataSource를 CountingDataSource로 감싸
 * 실제 커넥션 획득 횟수로 직접 검증한다.
 *
 * 복제는 FakeReplication.replicateAll()/replicateUpTo()를 부를 때만 일어나고, 시간은 MutableClock으로만 흐른다 —
 * Thread.sleep 없이 "복제 지연 중"과 "N초 경과"를 결정적으로 만든다.
 */
class ReplicaLagScenarioTest {

    private static final int USER_COUNT = 50;
    private static final Duration READ_YOUR_WRITES_WINDOW = Duration.ofSeconds(5);
    private static final Long USER_A = 1L;
    private static final Long USER_B = 2L;

    private AnnotationConfigApplicationContext context;
    private CountingDataSource master;
    private CountingDataSource replica;
    private FakeReplication replication;
    private MutableClock clock;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext(ReplicaLagTestConfig.class);
        master = context.getBean("masterDataSource", CountingDataSource.class);
        replica = context.getBean("replicaDataSource", CountingDataSource.class);
        replication = context.getBean(FakeReplication.class);
        clock = context.getBean(MutableClock.class);
        // 지연 커넥션 프록시는 "처음으로" 실제 커넥션을 얻을 때 기본 커넥션 설정(autoCommit, 격리 수준)을 확인하느라
        // 커넥션을 한 번 더 얻는다. 그 1회성 비용이 첫 측정에 섞이지 않도록, 트랜잭션 밖 쿼리 한 번으로 미리 치르고 0으로 맞춘다.
        new JdbcTemplate(context.getBean("routingDataSource", DataSource.class)).queryForObject("SELECT 1", Integer.class);
        resetConnectionCounts();
    }

    @AfterEach
    void tearDown() {
        // 모든 테스트가 같은 JUnit 스레드에서 돈다. 한 테스트가 신호를 흘리면 뒤 테스트들이 엉뚱하게 Master로 가서
        // 원인과 무관한 곳에서 연쇄 실패하므로, 신호 누락 검증은 각 테스트 안에서 끝내고 여기서는 격리만 한다.
        ReplicationRoutingContext.clear();
        if (replication != null) {
            replication.shutdown();
        }
        if (context != null) {
            context.close();
        }
    }

    // ───────────────────────── 1. 라우팅 / 문제 재현 ─────────────────────────

    @Test
    void 쓰기_트랜잭션은_Master로_읽기_전용_트랜잭션은_Replica로_라우팅된다() {
        ReplicaReadOrderService service = context.getBean(ReplicaReadOrderService.class);

        service.createOrder(USER_A, "keyboard");
        printConnections("ReplicaReadOrderService.createOrder");
        assertThat(master.count()).isEqualTo(1);
        assertThat(replica.count()).isZero();

        resetConnectionCounts();
        service.getMyOrders(USER_A);
        printConnections("ReplicaReadOrderService.getMyOrders");
        // 여기서 master=1, replica=0이 나오면: 트랜잭션 매니저가 readOnly 플래그를 기록하기 "전에" 커넥션을 얻어서
        // 라우팅이 readOnly=false로 판단한 것이다 (작업 순서 2-2 힌트 참고).
        assertThat(replica.count()).isEqualTo(1);
        assertThat(master.count()).isZero();
    }

    @Test
    void Replica만_보는_구조에서는_주문_직후_내_주문_목록에_방금_만든_주문이_보이지_않는다() {
        ReplicaReadOrderService service = context.getBean(ReplicaReadOrderService.class);

        service.createOrder(USER_A, "keyboard");

        // 커밋은 끝났지만 Replica에는 아직 복제되지 않았다 — 문서 1장의 CS 상황.
        assertThat(service.getMyOrders(USER_A)).isEmpty();

        // 몇 초 뒤 새로고침하면 보인다 = 최종적 일관성(Eventual Consistency).
        replication.replicateAll();
        assertThat(service.getMyOrders(USER_A)).extracting(Order::itemName).containsExactly("keyboard");
    }

    // ───────────────────────── 2. 틀리기 쉬운 접근: row 개수 비교 ─────────────────────────

    @Test
    void Row_개수_비교는_개수가_다를_때는_Master로_읽어_방금_만든_주문이_보인다() {
        RowCountComparisonOrderService service = context.getBean(RowCountComparisonOrderService.class);

        service.createOrder(USER_A, "keyboard");
        resetConnectionCounts();

        // Master 1건, Replica 0건 → 개수가 달라 Master로 간다. 여기까지만 보면 잘 동작하는 것 같다.
        assertThat(service.getMyOrders(USER_A)).extracting(Order::itemName).containsExactly("keyboard");
        assertThat(master.count()).isEqualTo(1);
        assertThat(replica.count()).isZero();
    }

    @Test
    void Row_개수_비교는_다른_삭제와_내_쓰기가_겹치면_복제_전인데도_Replica로_보내_주문이_사라진다() {
        RowCountComparisonOrderService service = context.getBean(RowCountComparisonOrderService.class);

        // B의 주문은 이미 Replica까지 복제된 상태.
        Long userBOrderId = service.createOrder(USER_B, "mouse");
        replication.replicateAll();

        // 운영자가 Master에서 B의 주문을 지우고(아직 복제 전), 그 사이 A가 주문한다.
        replication.deleteOnMaster(userBOrderId);
        service.createOrder(USER_A, "keyboard");
        System.out.println("[RowCountComparison] master rows=" + replication.masterOrderCount()
                + ", replica rows=" + replication.replicaOrderCount());

        resetConnectionCounts();
        // Master {A}, Replica {B} — 개수는 1 대 1로 같지만 "A의 쓰기"는 Replica에 없다.
        // 확인하고 싶은 건 "전체 개수 일치"가 아니라 "이 특정 쓰기의 반영 여부"라는 문서 3장의 지적이 그대로 드러난다.
        assertThat(service.getMyOrders(USER_A)).isEmpty();
        assertThat(replica.count()).isEqualTo(1);
        assertThat(master.count()).isZero();
    }

    // ───────────────────────── 3. 방안 ①: 시간 기반 Read-Your-Writes ─────────────────────────

    @Test
    void 시간_기반_방식은_쓰기_후_N초_동안은_Master로_읽어_방금_만든_주문이_보인다() {
        TimeBasedReadYourWritesOrderService service = context.getBean(TimeBasedReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard");
        resetConnectionCounts();
        clock.advance(READ_YOUR_WRITES_WINDOW.minusSeconds(1));

        assertThat(service.getMyOrders(USER_A)).extracting(Order::itemName).containsExactly("keyboard");
        assertThat(master.count()).isEqualTo(1);
        assertThat(replica.count()).isZero();
    }

    @Test
    void 시간_기반_방식에서_최근에_쓰지_않은_다른_사용자의_읽기는_계속_Replica로_간다() {
        TimeBasedReadYourWritesOrderService service = context.getBean(TimeBasedReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard");
        resetConnectionCounts();

        // Master가 Replica 부하를 대신 떠안는 건 "방금 쓴 사용자"로 한정되어야 한다.
        service.getMyOrders(USER_B);
        assertThat(replica.count()).isEqualTo(1);
        assertThat(master.count()).isZero();
    }

    @Test
    void 시간_기반_방식은_N초가_지나면_다시_Replica로_돌아간다() {
        TimeBasedReadYourWritesOrderService service = context.getBean(TimeBasedReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard");
        replication.replicateAll();
        clock.advance(READ_YOUR_WRITES_WINDOW.plusSeconds(1));
        resetConnectionCounts();

        assertThat(service.getMyOrders(USER_A)).extracting(Order::itemName).containsExactly("keyboard");
        assertThat(replica.count()).isEqualTo(1);
        assertThat(master.count()).isZero();
    }

    @Test
    void 시간_기반_방식은_복제_지연이_N초보다_길면_주문이_다시_사라진다_휴리스틱의_한계() {
        TimeBasedReadYourWritesOrderService service = context.getBean(TimeBasedReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard");
        // 복제가 윈도우보다 오래 밀린 상황. 이 방식은 복제 완료를 "확인"하지 않으므로 그냥 Replica로 돌아간다.
        clock.advance(READ_YOUR_WRITES_WINDOW.plusSeconds(1));

        assertThat(service.getMyOrders(USER_A)).isEmpty();
    }

    @Test
    void Master_강제_라우팅_컨텍스트는_읽기가_끝나면_정리되어야_한다() {
        TimeBasedReadYourWritesOrderService service = context.getBean(TimeBasedReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard");
        service.getMyOrders(USER_A); // 이 스레드에서 Master 강제 신호가 한 번 켜졌다 꺼져야 한다.
        resetConnectionCounts();

        assertThat(ReplicationRoutingContext.isMasterForced()).isFalse();

        // 같은 스레드(=스레드 풀에서 재사용된 요청 스레드)로 들어온 B의 읽기가 A의 신호를 물려받으면 안 된다.
        service.getMyOrders(USER_B);
        assertThat(replica.count()).isEqualTo(1);
        assertThat(master.count()).isZero();
    }

    // ───────────────────────── 3-1. 예외 경로: Master 강제 신호 정리 ─────────────────────────
    // 정상 경로만 보면 "조회 후 clear()"와 "finally에서 clear()"가 구분되지 않는다.
    // 신호를 켠 채로 조회가 실패하게 만들어, 예외가 나도 신호가 정리되는지 세 서비스 모두 같은 조건으로 확인한다.

    @Test
    void Row_개수_비교에서_Master_조회가_실패해도_강제_신호는_정리된다() {
        RowCountComparisonOrderService service = context.getBean(RowCountComparisonOrderService.class);

        service.createOrder(USER_A, "keyboard"); // Master 1건, Replica 0건 → 개수가 달라 Master 강제

        assertMasterSignalClearedAfterFailedRead(() -> service.getMyOrders(USER_A));
    }

    @Test
    void 시간_기반_방식에서_Master_조회가_실패해도_강제_신호는_정리된다() {
        TimeBasedReadYourWritesOrderService service = context.getBean(TimeBasedReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard"); // 윈도우 안 → Master 강제

        assertMasterSignalClearedAfterFailedRead(() -> service.getMyOrders(USER_A));
    }

    @Test
    void GTID_방식에서_Master_조회가_실패해도_강제_신호는_정리된다() {
        GtidTrackingReadYourWritesOrderService service =
                context.getBean(GtidTrackingReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard"); // 복제 전 → Master 강제

        assertMasterSignalClearedAfterFailedRead(() -> service.getMyOrders(USER_A));
    }

    private void assertMasterSignalClearedAfterFailedRead(Runnable readThatShouldGoToMaster) {
        breakMasterOrderSelect();

        assertThatThrownBy(readThatShouldGoToMaster::run).isInstanceOf(DataAccessException.class);

        assertThat(ReplicationRoutingContext.isMasterForced())
                .as("조회가 예외로 끝난 뒤에도 Master 강제 신호가 남아 있으면 안 된다")
                .isFalse();

        // 같은 스레드(=스레드 풀에서 재사용된 요청 스레드)로 들어온 다른 사용자의 평범한 readOnly 읽기가
        // 남은 신호 때문에 Master로 끌려가지 않는지 실제 커넥션으로도 확인한다.
        // ReplicaReadOrderService는 신호를 스스로 켜거나 끄지 않으므로, 남은 신호가 있으면 그대로 드러난다.
        resetConnectionCounts();
        context.getBean(ReplicaReadOrderService.class).getMyOrders(USER_B);
        assertThat(replica.count()).isEqualTo(1);
        assertThat(master.count()).isZero();
    }

    // Master 장애를 흉내 낸다. 테이블을 지우면 row 개수 비교(COUNT(*))나 복제 위치 조회(MAX(id))까지 먼저 터져서
    // "신호를 켠 뒤의 조회"까지 가지 못하므로, findByUserId가 고르는 컬럼 하나만 이름을 바꿔 그 쿼리만 실패하게 만든다.
    private void breakMasterOrderSelect() {
        new JdbcTemplate(master.getTargetDataSource())
                .execute("ALTER TABLE orders ALTER COLUMN item_name RENAME TO item_name_broken");
    }

    // ───────────────────────── 4. 방안 ②: 복제 위치(GTID) 추적 ─────────────────────────

    @Test
    void GTID_방식은_Replica가_내_쓰기_위치를_따라오기_전까지_Master로_읽는다() {
        GtidTrackingReadYourWritesOrderService service =
                context.getBean(GtidTrackingReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard");
        resetConnectionCounts();

        // 커밋 "전"의 위치를 기록했다면 여기서 Replica가 이미 따라왔다고 오판해 주문이 사라진다 (작업 순서 6 힌트 참고).
        assertThat(service.getMyOrders(USER_A)).extracting(Order::itemName).containsExactly("keyboard");
        assertThat(master.count()).isEqualTo(1);
        assertThat(replica.count()).isZero();
    }

    @Test
    void GTID_방식은_Replica가_내_쓰기_위치까지_따라오면_시간과_무관하게_즉시_Replica로_읽는다() {
        GtidTrackingReadYourWritesOrderService service =
                context.getBean(GtidTrackingReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard");
        replication.replicateAll();
        resetConnectionCounts();

        // 시계를 전혀 돌리지 않았다 — 시간 기반이었다면 아직 Master를 봤을 구간이다.
        assertThat(service.getMyOrders(USER_A)).extracting(Order::itemName).containsExactly("keyboard");
        assertThat(replica.count()).isEqualTo(1);
        assertThat(master.count()).isZero();
    }

    @Test
    void GTID_방식은_사용자마다_자기_쓰기_위치로_따로_판단한다() {
        GtidTrackingReadYourWritesOrderService service =
                context.getBean(GtidTrackingReadYourWritesOrderService.class);

        service.createOrder(USER_A, "keyboard");
        long positionAfterA = replication.masterExecutedPosition();
        service.createOrder(USER_B, "mouse");

        // A의 쓰기까지만 복제되고 B의 쓰기는 아직 복제 전.
        replication.replicateUpTo(positionAfterA);

        resetConnectionCounts();
        assertThat(service.getMyOrders(USER_A)).extracting(Order::itemName).containsExactly("keyboard");
        assertThat(replica.count()).isEqualTo(1);
        assertThat(master.count()).isZero();

        resetConnectionCounts();
        assertThat(service.getMyOrders(USER_B)).extracting(Order::itemName).containsExactly("mouse");
        assertThat(master.count()).isEqualTo(1);
        assertThat(replica.count()).isZero();
    }

    // ───────────────────────── 5. 같은 조건 동시성 비교 ─────────────────────────

    @Test
    void 동시에_여러_사용자가_주문_직후_조회하면_Replica만_보는_구조에서는_아무도_자기_주문을_못_본다() throws InterruptedException {
        ReplicaReadOrderService service = context.getBean(ReplicaReadOrderService.class);

        int seen = countUsersSeeingOwnOrderRightAfterWrite(service::createOrder, service::getMyOrders);
        System.out.println("[ReplicaReadOrderService] 자기 주문을 본 사용자: " + seen + " / " + USER_COUNT);

        // 복제는 테스트가 부르기 전엔 절대 일어나지 않으므로, 확률이 아니라 결정적으로 0명이다.
        assertThat(seen).isZero();
    }

    @Test
    void 동시에_여러_사용자가_주문_직후_조회해도_시간_기반_방식은_모두_자기_주문을_본다() throws InterruptedException {
        TimeBasedReadYourWritesOrderService service = context.getBean(TimeBasedReadYourWritesOrderService.class);

        int seen = countUsersSeeingOwnOrderRightAfterWrite(service::createOrder, service::getMyOrders);
        System.out.println("[TimeBasedReadYourWritesOrderService] 자기 주문을 본 사용자: " + seen + " / " + USER_COUNT);

        assertThat(seen).isEqualTo(USER_COUNT);
    }

    @Test
    void 동시에_여러_사용자가_주문_직후_조회해도_GTID_방식은_모두_자기_주문을_본다() throws InterruptedException {
        GtidTrackingReadYourWritesOrderService service =
                context.getBean(GtidTrackingReadYourWritesOrderService.class);

        int seen = countUsersSeeingOwnOrderRightAfterWrite(service::createOrder, service::getMyOrders);
        System.out.println("[GtidTrackingReadYourWritesOrderService] 자기 주문을 본 사용자: " + seen + " / " + USER_COUNT);

        assertThat(seen).isEqualTo(USER_COUNT);
    }

    // USER_COUNT명이 동시에 "주문 → 즉시 내 주문 목록 조회"를 하고, 방금 만든 주문을 본 사용자 수를 센다.
    private int countUsersSeeingOwnOrderRightAfterWrite(BiFunction<Long, String, Long> createOrder,
            Function<Long, List<Order>> getMyOrders) throws InterruptedException {
        AtomicInteger seen = new AtomicInteger();
        AtomicInteger userIdSequence = new AtomicInteger(1000);

        runConcurrently(USER_COUNT, () -> {
            long userId = userIdSequence.incrementAndGet();
            Long orderId = createOrder.apply(userId, "item-" + userId);
            boolean visible = getMyOrders.apply(userId).stream().anyMatch(order -> order.id().equals(orderId));
            if (visible) {
                seen.incrementAndGet();
            }
        });
        return seen.get();
    }

    private void runConcurrently(int taskCount, Runnable task) throws InterruptedException {
        AtomicInteger failureCount = new AtomicInteger();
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
                } catch (RuntimeException e) {
                    // 워커에서 난 예외는 submit()이 삼켜버리므로 직접 센다. 세지 않으면 "전원 예외로 실패"가
                    // "전원 자기 주문을 못 봄(seen=0)"과 구분되지 않아, 미구현 상태에서도 문제 재현 테스트가 통과해버린다.
                    failureCount.incrementAndGet();
                    System.out.println("[worker] " + e);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await();
        startLatch.countDown();
        doneLatch.await();
        executorService.shutdown();

        assertThat(failureCount.get()).as("워커 스레드에서 예외가 난 작업 수").isZero();
    }

    private void resetConnectionCounts() {
        master.reset();
        replica.reset();
    }

    private void printConnections(String label) {
        System.out.println("[" + label + "] master connections=" + master.count()
                + ", replica connections=" + replica.count());
    }

    // ───────────────────────── 테스트 전용 설정 ─────────────────────────

    @Configuration
    @EnableTransactionManagement
    static class ReplicaLagTestConfig {

        @Bean
        CountingDataSource masterDataSource() {
            return new CountingDataSource(h2("master"));
        }

        @Bean
        CountingDataSource replicaDataSource() {
            return new CountingDataSource(h2("replica"));
        }

        // 복제는 라우팅과 무관한 DB 내부 동작이므로, 카운팅 래퍼가 아닌 원본 DataSource에 붙인다.
        @Bean
        FakeReplication fakeReplication() {
            FakeReplication replication = new FakeReplication(
                    masterDataSource().getTargetDataSource(), replicaDataSource().getTargetDataSource());
            replication.createSchema();
            return replication;
        }

        @Bean
        @Primary
        DataSource routingDataSource() {
            return ReplicationRoutingDataSource.createLazyRoutingDataSource(masterDataSource(), replicaDataSource());
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new DataSourceTransactionManager(routingDataSource());
        }

        @Bean
        OrderJdbcRepository orderJdbcRepository() {
            return new OrderJdbcRepository(new JdbcTemplate(routingDataSource()));
        }

        @Bean
        MutableClock clock() {
            return new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        }

        @Bean
        ReplicaReadOrderService replicaReadOrderService() {
            return new ReplicaReadOrderService(orderJdbcRepository());
        }

        @Bean
        RowCountComparisonOrderService rowCountComparisonOrderService() {
            return new RowCountComparisonOrderService(orderJdbcRepository(), fakeReplication());
        }

        @Bean
        TimeBasedReadYourWritesOrderService timeBasedReadYourWritesOrderService() {
            return new TimeBasedReadYourWritesOrderService(orderJdbcRepository(), clock(), READ_YOUR_WRITES_WINDOW);
        }

        @Bean
        GtidTrackingReadYourWritesOrderService gtidTrackingReadYourWritesOrderService() {
            return new GtidTrackingReadYourWritesOrderService(orderJdbcRepository(), fakeReplication());
        }

        // 테스트마다 새 이름 → 매번 빈 DB. DB_CLOSE_DELAY=-1이 없으면 마지막 커넥션이 닫히는 순간 인메모리 DB가 사라진다.
        private static DataSource h2(String role) {
            return new SimpleDriverDataSource(new Driver(),
                    "jdbc:h2:mem:" + role + "_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        }
    }

    // 실제 커넥션을 몇 번 얻었는지 센다. 지연 커넥션 프록시 뒤에 있으므로 "실제로 SQL을 보낸 DB"만 집계된다.
    static class CountingDataSource extends DelegatingDataSource {

        private final AtomicInteger connectionCount = new AtomicInteger();

        CountingDataSource(DataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            connectionCount.incrementAndGet();
            return super.getConnection();
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            connectionCount.incrementAndGet();
            return super.getConnection(username, password);
        }

        int count() {
            return connectionCount.get();
        }

        void reset() {
            connectionCount.set(0);
        }
    }

    static class MutableClock extends Clock {

        private final AtomicReference<Instant> now;

        MutableClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void advance(Duration duration) {
            now.updateAndGet(instant -> instant.plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
