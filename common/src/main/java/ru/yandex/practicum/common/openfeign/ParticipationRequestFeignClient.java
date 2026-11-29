package ru.yandex.practicum.common.openfeign;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

@FeignClient(name = "request-service", contextId = "participationRequestFeignClient")
public interface ParticipationRequestFeignClient {

    @GetMapping("/internal/requests/event/{eventId}/confirmed-count")
    long getConfirmedCount(@PathVariable("eventId") Long eventId);

    @GetMapping("/internal/requests/events")
    Map<Long, Long> getConfirmedCounts(@RequestParam("ids") List<Long> ids);
}
