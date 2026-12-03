package ru.yandex.practicum.event.management.events.service;

import feign.FeignException;
import feign.RetryableException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.common.dto.UserDto;
import ru.yandex.practicum.common.dto.UserShortDto;
import ru.yandex.practicum.common.entity.Event;
import ru.yandex.practicum.common.openfeign.UserFeignClient;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class EventInitiators {
    private final UserFeignClient userClient;

    public Map<Long, UserShortDto> load(Collection<Event> events) {
        List<Long> ids = events.stream().filter(Objects::nonNull).map(Event::getInitiatorId)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            return userClient.getByIds(ids).stream().collect(Collectors.toMap(UserDto::getId,
                    user -> UserShortDto.builder().id(user.getId()).name(user.getName()).build()));
        } catch (RetryableException | FeignException.FeignServerException exception) {
            log.warn("User service is unavailable for event initiators: {}", exception.getMessage());
            return Map.of();
        }
    }

    public static UserShortDto display(Long id, Map<Long, UserShortDto> initiators) {
        if (id == null) {
            return null;
        }
        UserShortDto initiator = initiators.get(id);
        return initiator == null ? UserShortDto.builder().id(id).name("Имя недоступно").build() : initiator;
    }
}
