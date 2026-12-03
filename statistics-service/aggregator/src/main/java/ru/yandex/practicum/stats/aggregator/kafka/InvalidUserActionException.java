package ru.yandex.practicum.stats.aggregator.kafka;

class InvalidUserActionException extends RuntimeException {
    InvalidUserActionException(Throwable cause) {
        super("Could not read the user action Avro message", cause);
    }
}
