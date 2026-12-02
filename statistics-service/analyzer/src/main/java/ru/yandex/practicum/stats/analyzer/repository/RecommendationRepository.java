package ru.yandex.practicum.stats.analyzer.repository;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;

@Repository
public class RecommendationRepository {
    private static final RowMapper<EventScore> SCORE_MAPPER =
            (row, index) -> new EventScore(row.getLong("event_id"), row.getDouble("score"));

    private final JdbcClient jdbc;

    public RecommendationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void saveAction(UserActionAvro action) {
        BigDecimal weight = switch (action.getActionType()) {
            case VIEW -> BigDecimal.valueOf(4, 1);
            case REGISTER -> BigDecimal.valueOf(8, 1);
            case LIKE -> BigDecimal.valueOf(10, 1);
        };
        jdbc.sql("""
                INSERT INTO user_actions (user_id, event_id, weight, last_interaction_at)
                VALUES (:userId, :eventId, :weight, :occurredAt)
                ON CONFLICT (user_id, event_id) DO UPDATE SET
                    weight = GREATEST(user_actions.weight, EXCLUDED.weight),
                    last_interaction_at = GREATEST(user_actions.last_interaction_at, EXCLUDED.last_interaction_at)
                """)
                .param("userId", action.getUserId())
                .param("eventId", action.getEventId())
                .param("weight", weight)
                .param("occurredAt", action.getTimestamp().atOffset(ZoneOffset.UTC))
                .update();
    }

    public void saveSimilarity(EventSimilarityAvro similarity, Long sourceOffset, long kafkaOffset) {
        jdbc.sql("""
                INSERT INTO event_similarity (event_a, event_b, score, occurred_at, source_offset, kafka_offset)
                VALUES (:eventA, :eventB, :score, :occurredAt, :sourceOffset, :kafkaOffset)
                ON CONFLICT (event_a, event_b) DO UPDATE SET
                    score = EXCLUDED.score,
                    occurred_at = EXCLUDED.occurred_at,
                    source_offset = EXCLUDED.source_offset,
                    kafka_offset = EXCLUDED.kafka_offset
                WHERE (EXCLUDED.source_offset IS NOT NULL AND
                       (event_similarity.source_offset IS NULL
                        OR EXCLUDED.source_offset > event_similarity.source_offset))
                   OR (EXCLUDED.source_offset IS NULL AND event_similarity.source_offset IS NULL
                       AND EXCLUDED.kafka_offset > event_similarity.kafka_offset)
                """)
                .param("eventA", similarity.getEventA())
                .param("eventB", similarity.getEventB())
                .param("score", similarity.getScore())
                .param("occurredAt", similarity.getTimestamp().atOffset(ZoneOffset.UTC))
                .param("sourceOffset", sourceOffset, Types.BIGINT)
                .param("kafkaOffset", kafkaOffset)
                .update();
    }

    public List<EventScore> interactionScores(Collection<Long> eventIds) {
        return jdbc.sql("""
                SELECT event_id, SUM(weight) AS score
                FROM user_actions
                WHERE event_id IN (:eventIds)
                GROUP BY event_id
                """)
                .param("eventIds", eventIds)
                .query(SCORE_MAPPER)
                .list();
    }

    public List<EventScore> similarEvents(long eventId, long userId, int limit) {
        return jdbc.sql("""
                SELECT candidate.event_id, candidate.score
                FROM (
                    SELECT event_b AS event_id, score FROM event_similarity WHERE event_a = :eventId
                    UNION ALL
                    SELECT event_a AS event_id, score FROM event_similarity WHERE event_b = :eventId
                ) AS candidate
                WHERE candidate.score > 0 AND NOT EXISTS (
                    SELECT 1 FROM user_actions
                    WHERE user_id = :userId AND event_id = candidate.event_id
                )
                ORDER BY candidate.score DESC, candidate.event_id ASC
                LIMIT :limit
                """)
                .param("eventId", eventId)
                .param("userId", userId)
                .param("limit", limit)
                .query(SCORE_MAPPER)
                .list();
    }

    public List<EventScore> recommendations(long userId, int limit, int recentLimit, int neighborLimit) {
        return jdbc.sql("""
                WITH history AS (
                    SELECT event_id, weight, last_interaction_at
                    FROM user_actions WHERE user_id = :userId
                ), recent AS (
                    SELECT event_id FROM history
                    ORDER BY last_interaction_at DESC, event_id ASC
                    LIMIT :recentLimit
                ), candidate_edges AS (
                    SELECT s.event_b AS event_id, s.score
                    FROM recent r JOIN event_similarity s ON s.event_a = r.event_id
                    UNION ALL
                    SELECT s.event_a AS event_id, s.score
                    FROM recent r JOIN event_similarity s ON s.event_b = r.event_id
                ), candidates AS (
                    SELECT e.event_id
                    FROM candidate_edges e
                    WHERE e.score > 0 AND NOT EXISTS (SELECT 1 FROM history h WHERE h.event_id = e.event_id)
                    GROUP BY e.event_id
                    ORDER BY MAX(e.score) DESC, e.event_id ASC
                    LIMIT :limit
                ), neighbors AS (
                    SELECT c.event_id, h.event_id AS neighbor_id, h.weight, s.score
                    FROM candidates c JOIN event_similarity s ON s.event_a = c.event_id
                    JOIN history h ON h.event_id = s.event_b
                    UNION ALL
                    SELECT c.event_id, h.event_id AS neighbor_id, h.weight, s.score
                    FROM candidates c JOIN event_similarity s ON s.event_b = c.event_id
                    JOIN history h ON h.event_id = s.event_a
                ), ranked_neighbors AS (
                    SELECT event_id, weight, score,
                           ROW_NUMBER() OVER (PARTITION BY event_id ORDER BY score DESC, neighbor_id ASC) AS rank
                    FROM neighbors WHERE score > 0
                )
                SELECT event_id, SUM(weight * score) / SUM(score) AS score
                FROM ranked_neighbors WHERE rank <= :neighborLimit
                GROUP BY event_id
                ORDER BY score DESC, event_id ASC
                """)
                .param("userId", userId)
                .param("limit", limit)
                .param("recentLimit", recentLimit)
                .param("neighborLimit", neighborLimit)
                .query(SCORE_MAPPER)
                .list();
    }

    public record EventScore(long eventId, double score) {
    }
}
