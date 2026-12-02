package ru.yandex.practicum.stats.aggregator.service;

import org.springframework.stereotype.Component;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

@Component
public class SimilarityCalculator {
    private final Map<Long, Map<Long, Integer>> weightsByUser = new HashMap<>();
    private final Map<Long, Long> totalsByEvent = new HashMap<>();
    private final Map<EventPair, Long> minSumsByPair = new HashMap<>();
    private final Map<Long, Set<Long>> neighborsByEvent = new HashMap<>();

    public void process(UserActionAvro action, Consumer<List<EventSimilarityAvro>> publish) {
        long userId = action.getUserId();
        long eventId = action.getEventId();
        Map<Long, Integer> userWeights = weightsByUser.getOrDefault(userId, Map.of());
        int oldWeight = userWeights.getOrDefault(eventId, 0);
        int newWeight = weight(action.getActionType());
        if (newWeight <= oldWeight) {
            return;
        }

        long newTotal = totalsByEvent.getOrDefault(eventId, 0L) + newWeight - oldWeight;
        // Existing neighbors may need an update even if only the denominator changes.
        Set<Long> candidates = new TreeSet<>(neighborsByEvent.getOrDefault(eventId, Set.of()));
        candidates.addAll(userWeights.keySet());
        candidates.remove(eventId);

        Map<EventPair, Long> changedMinSums = new HashMap<>();
        List<EventSimilarityAvro> updates = new ArrayList<>();
        for (long neighborId : candidates) {
            int neighborWeight = userWeights.getOrDefault(neighborId, 0);
            int delta = Math.min(newWeight, neighborWeight) - Math.min(oldWeight, neighborWeight);
            EventPair pair = new EventPair(Math.min(eventId, neighborId), Math.max(eventId, neighborId));
            long minSum = minSumsByPair.getOrDefault(pair, 0L) + delta;
            if (delta > 0) {
                changedMinSums.put(pair, minSum);
            }
            if (minSum > 0) {
                double score = minSum / Math.sqrt((double) newTotal * totalsByEvent.get(neighborId));
                updates.add(EventSimilarityAvro.newBuilder()
                        .setEventA(pair.eventA())
                        .setEventB(pair.eventB())
                        .setScore(score)
                        .setTimestamp(action.getTimestamp())
                        .build());
            }
        }

        // Keep the previous state intact when Kafka needs to retry this input record.
        publish.accept(updates);
        weightsByUser.computeIfAbsent(userId, ignored -> new HashMap<>()).put(eventId, newWeight);
        totalsByEvent.put(eventId, newTotal);
        changedMinSums.forEach((pair, minSum) -> {
            minSumsByPair.put(pair, minSum);
            neighborsByEvent.computeIfAbsent(pair.eventA(), ignored -> new HashSet<>()).add(pair.eventB());
            neighborsByEvent.computeIfAbsent(pair.eventB(), ignored -> new HashSet<>()).add(pair.eventA());
        });
    }

    public void reset() {
        weightsByUser.clear();
        totalsByEvent.clear();
        minSumsByPair.clear();
        neighborsByEvent.clear();
    }

    private int weight(ActionTypeAvro type) {
        // Integer tenths preserve the exact sums for weights 0.4, 0.8 and 1.0.
        return switch (type) {
            case VIEW -> 4;
            case REGISTER -> 8;
            case LIKE -> 10;
        };
    }

    private record EventPair(long eventA, long eventB) {
    }
}
