package com.insurpay.fulfillment.repository;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Phase 3B (FIX 3A): Atomic Inbox deduplication using PostgreSQL ON CONFLICT DO NOTHING.
 * Runs inside the listener's @Transactional boundary so downstream failures roll back the inbox insert too.
 */
@Repository
public class InboxEventRepository {

    private final JdbcTemplate jdbcTemplate;

    public InboxEventRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean tryRecordEvent(UUID eventId, String eventType) {
        int rows = jdbcTemplate.update("""
                INSERT INTO fulfillment.inbox_events (event_id, event_type, processed_at)
                VALUES (?, ?, now())
                ON CONFLICT (event_id) DO NOTHING
                """, eventId, eventType);
        return rows == 1;
    }

    public boolean exists(UUID eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fulfillment.inbox_events WHERE event_id = ?",
                Integer.class,
                eventId
        );
        return count != null && count > 0;
    }
}
