package ru.yandex.practicum.stats.collector.grpc;

import com.google.protobuf.Empty;
import com.google.protobuf.util.Timestamps;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import net.devh.boot.grpc.server.service.GrpcService;
import org.apache.avro.AvroRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.KafkaException;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.yandex.practicum.stats.collector.kafka.UserActionPublisher;
import ru.yandex.practicum.stats.grpc.collector.UserActionControllerGrpc;
import ru.yandex.practicum.stats.grpc.collector.UserActionProto;

import java.io.IOException;
import java.time.Instant;

@GrpcService
public class UserActionController extends UserActionControllerGrpc.UserActionControllerImplBase {
    private static final Logger log = LoggerFactory.getLogger(UserActionController.class);

    private final UserActionPublisher publisher;

    public UserActionController(UserActionPublisher publisher) {
        this.publisher = publisher;
    }

    @Override
    public void collectUserAction(UserActionProto request, StreamObserver<Empty> responseObserver) {
        UserActionAvro action;
        try {
            action = toAvro(request);
        } catch (IllegalArgumentException exception) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription(exception.getMessage())
                    .asRuntimeException());
            return;
        }

        try {
            publisher.publish(action).whenComplete((result, error) -> {
                if (error != null) {
                    publicationFailed(action, responseObserver, error);
                    return;
                }
                responseObserver.onNext(Empty.getDefaultInstance());
                responseObserver.onCompleted();
            });
        } catch (IOException | AvroRuntimeException exception) {
            log.error("Failed to serialize action for event {}", action.getEventId(), exception);
            responseObserver.onError(Status.INTERNAL
                    .withDescription("Could not encode user action")
                    .asRuntimeException());
        } catch (KafkaException | org.apache.kafka.common.KafkaException exception) {
            publicationFailed(action, responseObserver, exception);
        }
    }

    private UserActionAvro toAvro(UserActionProto request) {
        if (request.getUserId() <= 0 || request.getEventId() <= 0) {
            throw new IllegalArgumentException("user_id and event_id must be positive");
        }
        if (!request.hasTimestamp() || !Timestamps.isValid(request.getTimestamp())) {
            throw new IllegalArgumentException("timestamp must be present and valid");
        }

        ActionTypeAvro actionType = switch (request.getActionType()) {
            case ACTION_VIEW -> ActionTypeAvro.VIEW;
            case ACTION_REGISTER -> ActionTypeAvro.REGISTER;
            case ACTION_LIKE -> ActionTypeAvro.LIKE;
            case UNRECOGNIZED -> throw new IllegalArgumentException(
                    "Unknown action_type: " + request.getActionTypeValue()
            );
        };

        return UserActionAvro.newBuilder()
                .setUserId(request.getUserId())
                .setEventId(request.getEventId())
                .setActionType(actionType)
                .setTimestamp(Instant.ofEpochMilli(Timestamps.toMillis(request.getTimestamp())))
                .build();
    }

    private void publicationFailed(UserActionAvro action, StreamObserver<Empty> responseObserver, Throwable error) {
        log.warn("Failed to publish action for event {}", action.getEventId(), error);
        responseObserver.onError(Status.UNAVAILABLE
                .withDescription("Could not publish user action")
                .asRuntimeException());
    }
}
