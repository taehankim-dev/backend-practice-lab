package com.dev.lab.scenario.replicalag;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

// 미리 제공되는 보일러플레이트. 라우팅 DataSource 위에 만든 JdbcTemplate을 받는다 —
// 그래서 이 클래스는 자신이 Master에 붙었는지 Replica에 붙었는지 모른다. 그 결정은 전적으로 라우팅의 몫이다.
// JPA 대신 JdbcTemplate을 쓰는 이유: @DataJpaTest는 DataSource를 내장 DB 하나로 갈아끼워서 라우팅 구조를 지워버린다.
public class OrderJdbcRepository {

    private final JdbcTemplate jdbcTemplate;

    public OrderJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Long save(Long userId, String itemName) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO orders (user_id, item_name) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, itemName);
            return ps;
        }, keyHolder);
        return Objects.requireNonNull(keyHolder.getKey()).longValue();
    }

    public List<Order> findByUserId(Long userId) {
        return jdbcTemplate.query("SELECT id, user_id, item_name FROM orders WHERE user_id = ? ORDER BY id",
                (rs, rowNum) -> new Order(rs.getLong("id"), rs.getLong("user_id"), rs.getString("item_name")),
                userId);
    }
}
