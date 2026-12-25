package com.insurpay.order.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PolicyQueryRepository {

    private final JdbcTemplate jdbcTemplate;

    public PolicyQueryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long countPolicies() {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders.policies", Long.class);
        return count != null ? count : 0L;
    }

    public List<String> explainPoliciesFilter(String userId, String status, int days) {
        Timestamp since = Timestamp.from(Instant.now().minus(days, ChronoUnit.DAYS));
        String sql = """
                EXPLAIN (ANALYZE, BUFFERS)
                SELECT id, product_type, status, premium_amount, created_at
                FROM orders.policies
                WHERE user_id = ?
                  AND status = ?
                  AND created_at >= ?
                ORDER BY created_at DESC
                LIMIT 20
                """;
        return jdbcTemplate.queryForList(sql, String.class, userId, status, since);
    }
}
