package ru.yandex.practicum.stats.analyzer.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import ru.yandex.practicum.stats.analyzer.repository.RecommendationRepository;
import ru.yandex.practicum.stats.analyzer.repository.RecommendationRepository.EventScore;
import ru.yandex.practicum.stats.grpc.dashboard.InteractionsCountRequestProto;
import ru.yandex.practicum.stats.grpc.dashboard.RecommendationsControllerGrpc;
import ru.yandex.practicum.stats.grpc.dashboard.RecommendedEventProto;
import ru.yandex.practicum.stats.grpc.dashboard.SimilarEventsRequestProto;
import ru.yandex.practicum.stats.grpc.dashboard.UserPredictionsRequestProto;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

@GrpcService
public class RecommendationsController extends RecommendationsControllerGrpc.RecommendationsControllerImplBase {
    private static final Logger log = LoggerFactory.getLogger(RecommendationsController.class);

    private final RecommendationRepository repository;
    private final int recentLimit;
    private final int neighborLimit;

    public RecommendationsController(RecommendationRepository repository,
                                     @Value("${recommendations.ranking.recent-limit}") int recentLimit,
                                     @Value("${recommendations.ranking.neighbor-limit}") int neighborLimit) {
        if (recentLimit <= 0 || neighborLimit <= 0) {
            throw new IllegalArgumentException("Recommendation limits must be positive");
        }
        this.repository = repository;
        this.recentLimit = recentLimit;
        this.neighborLimit = neighborLimit;
    }

    @Override
    public void getInteractionsCount(InteractionsCountRequestProto request,
                                     StreamObserver<RecommendedEventProto> observer) {
        var eventIds = new LinkedHashSet<>(request.getEventIdList());
        if (eventIds.stream().anyMatch(id -> id <= 0)) {
            invalid(observer, "event_id values must be positive");
            return;
        }
        if (eventIds.isEmpty()) {
            observer.onCompleted();
            return;
        }
        send(observer, () -> {
            Map<Long, Double> scores = new HashMap<>();
            for (EventScore score : repository.interactionScores(eventIds)) {
                scores.put(score.eventId(), score.score());
            }
            return eventIds.stream().map(id -> new EventScore(id, scores.getOrDefault(id, 0.0))).toList();
        });
    }

    @Override
    public void getSimilarEvents(SimilarEventsRequestProto request, StreamObserver<RecommendedEventProto> observer) {
        if (request.getUserId() <= 0 || request.getEventId() <= 0 || request.getMaxResults() <= 0) {
            invalid(observer, "user_id, event_id and max_results must be positive");
            return;
        }
        send(observer, () -> repository.similarEvents(request.getEventId(), request.getUserId(), request.getMaxResults()));
    }

    @Override
    public void getRecommendationsForUser(UserPredictionsRequestProto request,
                                          StreamObserver<RecommendedEventProto> observer) {
        if (request.getUserId() <= 0 || request.getMaxResults() <= 0) {
            invalid(observer, "user_id and max_results must be positive");
            return;
        }
        send(observer, () -> repository.recommendations(
                request.getUserId(), request.getMaxResults(), recentLimit, neighborLimit));
    }

    private void send(StreamObserver<RecommendedEventProto> observer, Supplier<List<EventScore>> query) {
        List<EventScore> results;
        try {
            results = query.get();
        } catch (DataAccessException exception) {
            log.error("Failed to query recommendation data", exception);
            observer.onError(Status.UNAVAILABLE.withDescription("Recommendation data is unavailable").asRuntimeException());
            return;
        }
        for (EventScore result : results) {
            observer.onNext(RecommendedEventProto.newBuilder()
                    .setEventId(result.eventId())
                    .setScore(result.score())
                    .build());
        }
        observer.onCompleted();
    }

    private void invalid(StreamObserver<RecommendedEventProto> observer, String message) {
        observer.onError(Status.INVALID_ARGUMENT.withDescription(message).asRuntimeException());
    }
}
