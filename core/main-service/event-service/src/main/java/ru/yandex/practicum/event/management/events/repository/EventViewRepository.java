package ru.yandex.practicum.event.management.events.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class EventViewRepository {
    private final JdbcClient jdbc;

    public void recordView(long userId, long eventId) {
        jdbc.sql("""
                INSERT INTO event_views (user_id, event_id) VALUES (:userId, :eventId)
                ON CONFLICT (user_id, event_id) DO NOTHING
                """)
                .param("userId", userId)
                .param("eventId", eventId)
                .update();
    }

    public boolean hasViewed(long userId, long eventId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM event_views WHERE user_id = :userId AND event_id = :eventId)")
                .param("userId", userId)
                .param("eventId", eventId)
                .query(Boolean.class)
                .single();
    }
}
