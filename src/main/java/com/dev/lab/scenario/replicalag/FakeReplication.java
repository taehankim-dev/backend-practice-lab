package com.dev.lab.scenario.replicalag;

import java.util.List;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;

// 미리 제공되는 보일러플레이트. MySQL의 비동기 복제(binlog → relay log → apply)를 대신한다.
// 라우팅 DataSource를 거치지 않고 Master/Replica 원본 DataSource에 직접 붙는다 — 복제는 애플리케이션 라우팅과 무관한 DB 내부 동작이기 때문이다.
//
// 복제는 자동으로 일어나지 않는다. replicateAll()/replicateUpTo()를 호출해야만 Replica가 따라온다.
// 즉 "호출 전까지는 영원히 복제 지연 상태"이므로, 지연 구간을 Thread.sleep 없이 테스트가 마음대로 만들 수 있다.
//
// GTID 대용: 이 랩의 orders는 AUTO_INCREMENT id로 쌓이므로, Master의 MAX(id)를 "Master가 실행한 복제 위치"로 쓴다.
// Replica 쪽 위치는 row에서 계산하지 않고 "마지막으로 적용 완료한 위치"를 따로 기억한다 — 실제 Replica가 gtid_executed를 따로 들고 있는 것과 같다.
public class FakeReplication {

    private static final String MASTER_DDL =
            "CREATE TABLE orders (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, item_name VARCHAR(100) NOT NULL)";
    // Replica에는 AUTO_INCREMENT가 없다 — 라우팅이 틀려서 쓰기가 Replica로 가면 id NULL 오류로 바로 드러나게 한다.
    private static final String REPLICA_DDL =
            "CREATE TABLE orders (id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL, item_name VARCHAR(100) NOT NULL)";

    private final JdbcTemplate master;
    private final JdbcTemplate replica;
    private volatile long appliedPosition;

    public FakeReplication(DataSource masterDataSource, DataSource replicaDataSource) {
        this.master = new JdbcTemplate(masterDataSource);
        this.replica = new JdbcTemplate(replicaDataSource);
    }

    public void createSchema() {
        master.execute(MASTER_DDL);
        replica.execute(REPLICA_DDL);
    }

    // Master의 id <= position 구간을 Replica에 그대로 옮긴다(그 구간에서 Master에서 지워진 row는 Replica에서도 지운다).
    public synchronized void replicateUpTo(long position) {
        List<Order> rows = master.query("SELECT id, user_id, item_name FROM orders WHERE id <= ?",
                (rs, rowNum) -> new Order(rs.getLong("id"), rs.getLong("user_id"), rs.getString("item_name")),
                position);
        replica.update("DELETE FROM orders WHERE id <= ?", position);
        for (Order row : rows) {
            replica.update("INSERT INTO orders (id, user_id, item_name) VALUES (?, ?, ?)",
                    row.id(), row.userId(), row.itemName());
        }
        appliedPosition = Math.max(appliedPosition, position);
    }

    public void replicateAll() {
        replicateUpTo(masterExecutedPosition());
    }

    // 별도 커넥션(autocommit)으로 읽는다 — 아직 커밋되지 않은 다른 트랜잭션의 쓰기는 보이지 않는다(READ COMMITTED).
    public long masterExecutedPosition() {
        Long max = master.queryForObject("SELECT COALESCE(MAX(id), 0) FROM orders", Long.class);
        return max == null ? 0 : max;
    }

    public long replicaAppliedPosition() {
        return appliedPosition;
    }

    // 문서 3장 "틀리기 쉬운 접근"용. 실제 MySQL에서는 매 요청마다 돌리기엔 무거운 COUNT(*)라는 점을 기억해둘 것.
    public long masterOrderCount() {
        return master.queryForObject("SELECT COUNT(*) FROM orders", Long.class);
    }

    public long replicaOrderCount() {
        return replica.queryForObject("SELECT COUNT(*) FROM orders", Long.class);
    }

    // 운영자가 Master에서 직접 지운 상황(아직 복제 전)을 만든다. 테스트 전용.
    public void deleteOnMaster(Long orderId) {
        master.update("DELETE FROM orders WHERE id = ?", orderId);
    }

    // 인메모리 DB를 DB_CLOSE_DELAY=-1로 띄우므로, 테스트가 끝나면 명시적으로 내려야 메모리에 쌓이지 않는다.
    public void shutdown() {
        master.execute("SHUTDOWN");
        replica.execute("SHUTDOWN");
    }
}
