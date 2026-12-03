package ru.yandex.practicum.event.management.controller.event;

import io.grpc.StatusRuntimeException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.yandex.practicum.common.dto.EventFullDto;
import ru.yandex.practicum.common.dto.EventShortDto;
import ru.yandex.practicum.common.exception.BadRequestException;
import ru.yandex.practicum.event.management.controller.api.event.PublicEventControllerApi;
import ru.yandex.practicum.event.management.events.service.EventRatings;
import ru.yandex.practicum.event.management.events.service.EventService;

import java.time.LocalDateTime;
import java.util.List;

import static ru.yandex.practicum.common.config.JacksonConfig.DATE_TIME_FORMAT;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/events")
public class PublicEventController implements PublicEventControllerApi {
    private final EventService eventService;

    @Override
    public List<EventShortDto> getEvents(
            @RequestParam(required = false) String text,
            @RequestParam(required = false) List<Long> categories,
            @RequestParam(required = false) Boolean paid,
            @RequestParam(required = false) @DateTimeFormat(pattern = DATE_TIME_FORMAT) LocalDateTime rangeStart,
            @RequestParam(required = false) @DateTimeFormat(pattern = DATE_TIME_FORMAT) LocalDateTime rangeEnd,
            @RequestParam(defaultValue = "false") Boolean onlyAvailable,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int from,
            @RequestParam(defaultValue = "10") int size) {

        log.info("GET /events with params: text={}, categories={}, paid={}, rangeStart={}, rangeEnd={}, " +
                        "onlyAvailable={}, sort={}, from={}, size={}",
                text, categories, paid, rangeStart, rangeEnd, onlyAvailable, sort, from, size);

        return eventService.getPublicEvents(text, categories, paid, rangeStart, rangeEnd,
                onlyAvailable, sort, from, size);
    }

    @Override
    public EventFullDto getEvent(Long id, Long userId) {
        log.info("GET /events/{}", id);
        return eventService.getPublicEvent(id, positiveUserId(userId));
    }

    @Override
    public List<EventShortDto> getRecommendations(Long userId, int maxResults) {
        return eventService.getRecommendations(positiveUserId(userId), maxResults);
    }

    @Override
    public ResponseEntity<Void> like(Long eventId, Long userId) {
        eventService.likeEvent(eventId, positiveUserId(userId));
        return ResponseEntity.ok().build();
    }

    @ExceptionHandler(StatusRuntimeException.class)
    public ResponseEntity<Void> handleGrpcFailure(StatusRuntimeException exception, HttpServletRequest request) {
        log.warn("gRPC call failed for {} {}: {}", request.getMethod(), request.getRequestURI(), exception.getStatus());
        HttpStatus status = EventRatings.isUnavailable(exception)
                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
        return ResponseEntity.status(status).build();
    }

    private long positiveUserId(Long userId) {
        if (userId == null || userId <= 0) {
            throw new BadRequestException(USER_ID_HEADER + " must be a positive user ID");
        }
        return userId;
    }
}
