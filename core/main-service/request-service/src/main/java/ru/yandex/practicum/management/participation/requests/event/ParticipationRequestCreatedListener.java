package ru.yandex.practicum.management.participation.requests.event;

import io.grpc.StatusRuntimeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import ru.yandex.practicum.statistics.client.controller.CollectorClient;

@Slf4j
@Component
@RequiredArgsConstructor
public class ParticipationRequestCreatedListener {
    private final CollectorClient collector;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRequestCreated(ParticipationRequestCreated event) {
        try {
            collector.sendRegister(event.requesterId(), event.eventId());
        } catch (StatusRuntimeException exception) {
            log.warn("Failed to send REGISTER for request {} (user {}, event {}): {}",
                    event.requestId(), event.requesterId(), event.eventId(), exception.getStatus());
        }
    }
}
