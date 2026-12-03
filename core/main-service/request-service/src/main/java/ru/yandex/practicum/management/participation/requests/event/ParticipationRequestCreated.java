package ru.yandex.practicum.management.participation.requests.event;

public record ParticipationRequestCreated(long requestId, long requesterId, long eventId) {
}
