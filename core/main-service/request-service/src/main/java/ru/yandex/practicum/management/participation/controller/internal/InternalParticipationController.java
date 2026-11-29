package ru.yandex.practicum.management.participation.controller.internal;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import ru.yandex.practicum.management.participation.requests.service.ParticipationRequestService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/internal/requests")
@RequiredArgsConstructor
public class InternalParticipationController {

    private final ParticipationRequestService requestService;

    @GetMapping("/event/{eventId}/confirmed-count")
    public long getConfirmedCount(@PathVariable Long eventId) {
        return requestService.getConfirmedCount(eventId);
    }

    @GetMapping("/events")
    public Map<Long, Long> getConfirmedCounts(@RequestParam("ids") List<Long> ids) {
        return requestService.getConfirmedCounts(ids);
    }
}