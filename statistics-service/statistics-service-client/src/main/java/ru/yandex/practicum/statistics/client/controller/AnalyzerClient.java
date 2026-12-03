package ru.yandex.practicum.statistics.client.controller;

import net.devh.boot.grpc.client.inject.GrpcClient;
import ru.yandex.practicum.stats.grpc.dashboard.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class AnalyzerClient {
    @GrpcClient("analyzer")
    private RecommendationsControllerGrpc.RecommendationsControllerBlockingStub client;

    public List<RecommendedEventProto> getInteractionsCount(Collection<Long> eventIds) {
        InteractionsCountRequestProto request = InteractionsCountRequestProto.newBuilder()
                .addAllEventId(eventIds)
                .build();
        return readAll(client.withDeadlineAfter(2, TimeUnit.SECONDS).getInteractionsCount(request));
    }

    public List<RecommendedEventProto> getRecommendations(long userId, int maxResults) {
        UserPredictionsRequestProto request = UserPredictionsRequestProto.newBuilder()
                .setUserId(userId)
                .setMaxResults(maxResults)
                .build();
        return readAll(client.withDeadlineAfter(2, TimeUnit.SECONDS).getRecommendationsForUser(request));
    }

    public List<RecommendedEventProto> getSimilarEvents(long eventId, long userId, int maxResults) {
        SimilarEventsRequestProto request = SimilarEventsRequestProto.newBuilder()
                .setEventId(eventId)
                .setUserId(userId)
                .setMaxResults(maxResults)
                .build();
        return readAll(client.withDeadlineAfter(2, TimeUnit.SECONDS).getSimilarEvents(request));
    }

    private List<RecommendedEventProto> readAll(Iterator<RecommendedEventProto> stream) {
        List<RecommendedEventProto> results = new ArrayList<>();
        stream.forEachRemaining(results::add);
        return results;
    }
}
