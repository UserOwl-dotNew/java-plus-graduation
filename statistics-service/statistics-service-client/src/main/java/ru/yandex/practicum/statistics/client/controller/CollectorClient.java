package ru.yandex.practicum.statistics.client.controller;

import com.google.protobuf.Timestamp;
import net.devh.boot.grpc.client.inject.GrpcClient;
import ru.yandex.practicum.stats.grpc.collector.ActionTypeProto;
import ru.yandex.practicum.stats.grpc.collector.UserActionControllerGrpc;
import ru.yandex.practicum.stats.grpc.collector.UserActionProto;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

public class CollectorClient {
    @GrpcClient("collector")
    private UserActionControllerGrpc.UserActionControllerBlockingStub client;

    public void sendView(long userId, long eventId) {
        send(userId, eventId, ActionTypeProto.ACTION_VIEW);
    }

    public void sendLike(long userId, long eventId) {
        send(userId, eventId, ActionTypeProto.ACTION_LIKE);
    }

    public void sendRegister(long userId, long eventId) {
        send(userId, eventId, ActionTypeProto.ACTION_REGISTER);
    }

    private void send(long userId, long eventId, ActionTypeProto actionType) {
        Instant now = Instant.now();
        Timestamp timestamp = Timestamp.newBuilder().setSeconds(now.getEpochSecond()).setNanos(now.getNano()).build();
        UserActionProto request = UserActionProto.newBuilder()
                .setUserId(userId)
                .setEventId(eventId)
                .setActionType(actionType)
                .setTimestamp(timestamp)
                .build();
        client.withDeadlineAfter(2, TimeUnit.SECONDS).collectUserAction(request);
    }
}
