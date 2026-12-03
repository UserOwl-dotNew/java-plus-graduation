package ru.yandex.practicum.event.management.events.service;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.common.entity.Event;
import ru.yandex.practicum.statistics.client.controller.AnalyzerClient;
import ru.yandex.practicum.stats.grpc.dashboard.RecommendedEventProto;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class EventRatings {
    private final AnalyzerClient analyzer;

    public Map<Long, Double> load(Collection<Event> events) {
        List<Long> ids = events.stream().filter(Objects::nonNull).map(Event::getId)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            return analyzer.getInteractionsCount(ids).stream().collect(Collectors.toMap(
                    RecommendedEventProto::getEventId, RecommendedEventProto::getScore, Double::max));
        } catch (StatusRuntimeException exception) {
            if (!isUnavailable(exception)) {
                throw exception;
            }
            log.warn("Analyzer is unavailable, using default ratings: {}", exception.getStatus());
            return Map.of();
        }
    }

    public static boolean isUnavailable(StatusRuntimeException exception) {
        Status.Code code = exception.getStatus().getCode();
        return code == Status.Code.UNAVAILABLE || code == Status.Code.DEADLINE_EXCEEDED;
    }
}
