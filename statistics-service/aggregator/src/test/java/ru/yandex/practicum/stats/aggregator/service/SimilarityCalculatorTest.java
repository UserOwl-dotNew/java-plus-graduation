package ru.yandex.practicum.stats.aggregator.service;

import org.junit.jupiter.api.Test;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SimilarityCalculatorTest {
    private static final Instant TIMESTAMP = Instant.parse("2026-12-01T12:00:00Z");

    private final SimilarityCalculator calculator = new SimilarityCalculator();
    private final List<EventSimilarityAvro> updates = new ArrayList<>();

    @Test
    void usesNewTotalOnNextPublishedUpdateWhenOnlyDenominatorChanges() {
        calculator.process(action(1, 200, ActionTypeAvro.VIEW), updates::addAll);
        calculator.process(action(1, 100, ActionTypeAvro.VIEW), updates::addAll);
        calculator.process(action(2, 100, ActionTypeAvro.REGISTER), updates::addAll);
        calculator.process(action(2, 100, ActionTypeAvro.VIEW), updates::addAll);

        assertEquals(1, updates.size());
        assertEquals(1.0, updates.getFirst().getScore(), 1e-10);

        calculator.process(action(1, 200, ActionTypeAvro.LIKE), updates::addAll);

        assertEquals(2, updates.size());
        EventSimilarityAvro latest = updates.getLast();
        assertEquals(100L, latest.getEventA());
        assertEquals(200L, latest.getEventB());
        assertEquals(4.0 / Math.sqrt(120), latest.getScore(), 1e-10);
        assertEquals(TIMESTAMP, latest.getTimestamp());
    }

    @Test
    void retriesAnActionWithoutLosingItsUpdateAfterAPublishFailure() {
        UserActionAvro second = action(1, 200, ActionTypeAvro.LIKE);
        calculator.process(action(1, 100, ActionTypeAvro.REGISTER), updates::addAll);
        assertThrows(IllegalStateException.class, () -> calculator.process(second, messages -> {
            throw new IllegalStateException("Kafka is unavailable");
        }));

        calculator.process(second, updates::addAll);

        assertEquals(1, updates.size());
        assertEquals(8.0 / Math.sqrt(80), updates.getFirst().getScore(), 1e-10);
    }

    private UserActionAvro action(long userId, long eventId, ActionTypeAvro type) {
        return UserActionAvro.newBuilder()
                .setUserId(userId)
                .setEventId(eventId)
                .setActionType(type)
                .setTimestamp(TIMESTAMP)
                .build();
    }
}
