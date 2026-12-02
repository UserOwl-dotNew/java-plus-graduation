package ru.yandex.practicum.event.management.events.service;

import feign.FeignException;
import feign.RetryableException;
import io.grpc.StatusRuntimeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.common.dto.EventFullDto;
import ru.yandex.practicum.common.dto.EventShortDto;
import ru.yandex.practicum.common.dto.UserDto;
import ru.yandex.practicum.common.dto.UserShortDto;
import ru.yandex.practicum.common.entity.Category;
import ru.yandex.practicum.common.entity.Event;
import ru.yandex.practicum.common.entity.User;
import ru.yandex.practicum.common.enums.AdminStateAction;
import ru.yandex.practicum.common.enums.EventState;
import ru.yandex.practicum.common.enums.SortType;
import ru.yandex.practicum.common.exception.BadRequestException;
import ru.yandex.practicum.common.exception.ConflictException;
import ru.yandex.practicum.common.exception.NotFoundException;
import ru.yandex.practicum.common.exception.ValidationException;
import ru.yandex.practicum.common.openfeign.ParticipationRequestFeignClient;
import ru.yandex.practicum.common.openfeign.UserFeignClient;
import ru.yandex.practicum.event.management.categories.repository.CategoryRepository;
import ru.yandex.practicum.event.management.events.dto.NewEventDto;
import ru.yandex.practicum.event.management.events.dto.UpdateEventAdminRequest;
import ru.yandex.practicum.event.management.events.dto.UpdateEventUserRequest;
import ru.yandex.practicum.event.management.events.mapper.EventMapper;
import ru.yandex.practicum.event.management.events.repository.EventRepository;
import ru.yandex.practicum.event.management.events.repository.EventRepositoryCustom;
import ru.yandex.practicum.event.management.events.repository.EventViewRepository;
import ru.yandex.practicum.event.management.events.utils.EventUpdateUtils;
import ru.yandex.practicum.statistics.client.controller.AnalyzerClient;
import ru.yandex.practicum.statistics.client.controller.CollectorClient;
import ru.yandex.practicum.stats.grpc.dashboard.RecommendedEventProto;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EventServiceImpl implements EventService {

    private final EventRepository repository;
    private final EventMapper mapper;
    private final AnalyzerClient analyzer;
    private final CollectorClient collector;
    private final EventRatings eventRatings;
    private final EventInitiators eventInitiators;
    private final EventViewRepository eventViews;
    private final UserFeignClient userClient;
    private final ParticipationRequestFeignClient participationRequestClient;
    private final CategoryRepository categoryRepository;
    private final EventRepositoryCustom eventRepositoryCustom;

    @Override
    public List<EventFullDto> getAdminEvents(List<Long> users, List<EventState> states, List<Long> categories,
                                             LocalDateTime rangeStart, LocalDateTime rangeEnd, int from, int size) {
        boolean findWithConfirmedRequests = false;

        if (users != null && users.contains(0L)) {
            findWithConfirmedRequests = true;
            users = null;
        }

        if (categories != null && categories.contains(0L)) {
            categories = null;
        }

        log.info("getAdminEvents: users={}, states={}, categories={}, rangeStart={}, rangeEnd={}, from={}, size={}",
                users, states, categories, rangeStart, rangeEnd, from, size);

        Pageable pageable = PageRequest.of(from / size, size);

        Page<Event> page = eventRepositoryCustom.findAllByAdminFilters(
                users,
                states,
                categories,
                rangeStart,
                rangeEnd,
                pageable
        );

        if (page == null || page.getContent() == null || page.getContent().isEmpty()) {
            return List.of();
        }

        List<Event> events = page.getContent();
        Optional<Map<Long, Long>> countsResult = loadConfirmedCounts(events);
        Map<Long, Long> confirmedCounts = countsResult.orElseGet(Map::of);

        if (findWithConfirmedRequests) {
            events = events.stream()
                    .filter(event -> confirmedCounts.getOrDefault(event.getId(), 0L) > 0)
                    .toList();
        }

        Map<Long, Double> ratings = eventRatings.load(events);
        Map<Long, UserShortDto> initiators = eventInitiators.load(events);
        return events.stream()
                .map(event -> {
                    EventFullDto dto = mapper.toFullDto(event);
                    dto.setConfirmedRequests(confirmedCounts.getOrDefault(event.getId(), 0L));
                    dto.setRating(ratings.getOrDefault(event.getId(), 0.0));
                    dto.setInitiator(EventInitiators.display(event.getInitiatorId(), initiators));
                    return dto;
                })
                .toList();
    }

    @Override
    @Transactional
    public EventFullDto updateAdminEvent(Long eventId, UpdateEventAdminRequest request) {
        log.info("Updating event by admin: eventId={}, request={}", eventId, request);

        Event event = getEventEntity(eventId);

        if (request.getStateAction() == AdminStateAction.PUBLISH_EVENT) {
            if (event.getState() != EventState.PENDING) {
                throw new ConflictException("Cannot publish the event because it's not in PENDING state");
            }

            if (request.getEventDate() != null &&
                    request.getEventDate().isBefore(LocalDateTime.now().plusHours(1))) {
                throw new ConflictException("Event date must be at least 1 hour from now");
            }
        }

        if (request.getStateAction() == AdminStateAction.REJECT_EVENT) {
            if (event.getState() == EventState.PUBLISHED) {
                throw new ConflictException("Cannot reject published event");
            }
        }

        if (request.getParticipantLimit() != null && request.getParticipantLimit() < 0) {
            throw new BadRequestException("Participant limit must be positive or zero");
        }

        Category category = null;
        if (request.getCategory() != null) {
            category = getCategoryEntity(request.getCategory());
        }

        EventUpdateUtils.updateFromAdmin(event, request, category);

        if (request.getStateAction() != null) {
            switch (request.getStateAction()) {
                case PUBLISH_EVENT:
                    event.setState(EventState.PUBLISHED);
                    event.setPublishedOn(LocalDateTime.now());
                    break;
                case REJECT_EVENT:
                    event.setState(EventState.CANCELED);
                    break;
            }
        }

        event = repository.save(event);
        return enrichWithRatingAndRequests(event);
    }

    @Override
    public List<EventShortDto> getUserEvents(Long userId, int from, int size) {
        log.info("Getting events for user: userId={}", userId);

        User user = getUserEntity(userId);
        UserShortDto initiator = UserShortDto.builder().id(user.getId()).name(user.getName()).build();

        Pageable pageable = PageRequest.of(from / size, size);
        List<Event> events = repository.findByInitiatorId(userId, pageable).getContent();
        Map<Long, Double> ratings = eventRatings.load(events);
        Map<Long, Long> confirmed = loadConfirmedCounts(events).orElseGet(Map::of);
        return events.stream()
                .map(event -> toShortDto(event, confirmed, ratings, initiator))
                .toList();
    }

    @Override
    @Transactional
    public EventFullDto createEvent(Long userId, NewEventDto dto) {
        log.info("Creating event for user: userId={}, dto={}", userId, dto);

        if (dto.getDescription() == null || dto.getDescription().isBlank()) {
            throw new ValidationException("description must not be blank");
        }

        if (dto.getAnnotation() == null || dto.getAnnotation().isBlank()) {
            throw new ValidationException("annotation must not be blank");
        }

        if (dto.getParticipantLimit() != null && dto.getParticipantLimit() < 0) {
            throw new BadRequestException("Participant limit cannot be negative");
        }

        User user = getUserEntity(userId);

        Category category = getCategoryEntity(dto.getCategory());

        if (dto.getEventDate().isBefore(LocalDateTime.now().plusHours(2))) {
            throw new BadRequestException("Event date must be at least 2 hours from now");
        }

        Event event = mapper.toEntity(dto, category, user.getId());
        event.setState(EventState.PENDING);
        event.setCreatedOn(LocalDateTime.now());
        event.setPaid(dto.getPaid() != null ? dto.getPaid() : false);
        event.setParticipantLimit(dto.getParticipantLimit() != null ? dto.getParticipantLimit() : 0);
        event.setRequestModeration(dto.getRequestModeration() != null ? dto.getRequestModeration() : true);

        event = repository.save(event);
        log.info("Created event with id: {}", event.getId());

        return enrichWithRatingAndRequests(event,
                UserShortDto.builder().id(user.getId()).name(user.getName()).build());
    }

    @Override
    public EventFullDto getUserEvent(Long userId, Long eventId) {
        log.info("Getting event for user: userId={}, eventId={}", userId, eventId);

        User user = getUserEntity(userId);

        Event event = getEventEntity(eventId);

        if (event.getParticipantLimit() < 0) {
            throw new BadRequestException("Participant limit not be negative");
        }

        if (!event.getInitiatorId().equals(userId)) {
            throw new NotFoundException("Event with id " + eventId + " not found for user " + userId);
        }

        return enrichWithRatingAndRequests(event,
                UserShortDto.builder().id(user.getId()).name(user.getName()).build());
    }

    @Override
    @Transactional
    public EventFullDto updateUserEvent(Long userId, Long eventId, UpdateEventUserRequest request) {
        log.info("Updating event by user: userId={}, eventId={}, request={}", userId, eventId, request);

        User user = getUserEntity(userId);

        Event event = getEventEntity(eventId);

        if (!event.getInitiatorId().equals(userId)) {
            throw new NotFoundException("Event with id " + eventId + " not found for user " + userId);
        }

        if (event.getState() == EventState.PUBLISHED) {
            throw new ConflictException("Only pending or canceled events can be changed");
        }

        if (request.getEventDate() != null &&
                request.getEventDate().isBefore(LocalDateTime.now().plusHours(2))) {
            throw new BadRequestException("Event date must be at least 2 hours from now");
        }

        if (request.getParticipantLimit() != null && request.getParticipantLimit() < 0) {
            throw new BadRequestException("Participant Limit must be positive or zero");
        }

        Category category = null;

        if (request.getCategory() != null) {
            category = getCategoryEntity(request.getCategory());
        }

        EventUpdateUtils.updateFromUser(event, request, category);

        if (request.getStateAction() != null) {
            switch (request.getStateAction()) {
                case SEND_TO_REVIEW -> event.setState(EventState.PENDING);
                case CANCEL_REVIEW -> event.setState(EventState.CANCELED);
                default -> throw new BadRequestException("Unknown state action: " + request.getStateAction());
            }
        }

        event = repository.save(event);
        log.info("Updated event with id: {}", eventId);

        return enrichWithRatingAndRequests(event,
                UserShortDto.builder().id(user.getId()).name(user.getName()).build());
    }

    @Override
    public List<EventShortDto> getPublicEvents(String text, List<Long> categories, Boolean paid, LocalDateTime rangeStart, LocalDateTime rangeEnd, Boolean onlyAvailable, String sort, int from, int size) {
        log.info("Getting public events with filters: text={}, categories={}, paid={}, rangeStart={}, rangeEnd={}, " +
                        "onlyAvailable={}, sort={}, from={}, size={}",
                text, categories, paid, rangeStart, rangeEnd, onlyAvailable, sort, from, size);

        if (rangeStart == null) {
            rangeStart = LocalDateTime.now();
        }

        if (rangeEnd == null) {
            rangeEnd = LocalDateTime.now().plusYears(100);
        }

        if (rangeStart.isAfter(rangeEnd)) {
            throw new BadRequestException("Range end do not to be after range start");
        }

        if (text == null) {
            text = "";
        }

        if (from < 0 || size <= 0) {
            throw new BadRequestException("from must be non-negative and size must be positive");
        }
        boolean sortByRating = SortType.RATING.name().equalsIgnoreCase(sort)
                || SortType.VIEWS.name().equalsIgnoreCase(sort);
        boolean availableOnly = Boolean.TRUE.equals(onlyAvailable);
        boolean pageAfterFiltering = sortByRating || availableOnly || from % size != 0;
        Pageable pageable = pageAfterFiltering ? Pageable.unpaged()
                : PageRequest.of(from / size, size, Sort.by("eventDate").ascending());

        List<Event> events = eventRepositoryCustom.findPublishedEvents(
                text, categories, paid, rangeStart, rangeEnd, pageable).getContent();
        Optional<Map<Long, Long>> countsResult = loadConfirmedCounts(events);
        Map<Long, Long> confirmed = countsResult.orElseGet(Map::of);
        if (availableOnly) {
            events = events.stream()
                    .filter(event -> event.getParticipantLimit() == 0
                            || (countsResult.isPresent()
                            && confirmed.getOrDefault(event.getId(), 0L) < event.getParticipantLimit()))
                    .toList();
        }

        Map<Long, Double> ratings = eventRatings.load(events);
        if (sortByRating) {
            events = events.stream()
                    .sorted(Comparator.comparingDouble((Event event) -> ratings.getOrDefault(event.getId(), 0.0))
                            .reversed().thenComparing(Event::getId))
                    .toList();
        }
        if (pageAfterFiltering) {
            events = events.stream().skip(from).limit(size).toList();
        }
        return toShortDtos(events, confirmed, ratings);
    }

    @Override
    public List<Event> getEventsByIds(List<Long> ids) {
        return repository.findAllById(ids);
    }

    @Override
    public boolean existsByInitiatorId(Long id) {
        return repository.existsByInitiatorId(id);
    }

    @Override
    public EventFullDto getEventFullDto(Long eventId) {
        Event event = getEventEntity(eventId);
        EventFullDto dto = mapper.toFullDto(event);
        dto.setInitiator(getInitiatorForResponse(event.getInitiatorId()));
        return dto;
    }

    @Override
    @Transactional
    public EventFullDto getPublicEvent(Long eventId, long userId) {
        Event event = getPublishedEvent(eventId);
        EventFullDto dto = enrichWithRatingAndRequests(event);
        eventViews.recordView(userId, eventId);
        try {
            collector.sendView(userId, eventId);
        } catch (StatusRuntimeException exception) {
            if (!EventRatings.isUnavailable(exception)) {
                throw exception;
            }
            log.warn("Collector is unavailable, skipping view for event {}: {}", eventId, exception.getStatus());
        }
        return dto;
    }

    @Override
    public void likeEvent(Long eventId, long userId) {
        getPublishedEvent(eventId);
        if (!eventViews.hasViewed(userId, eventId)) {
            throw new BadRequestException("Поставить лайк можно после просмотра события");
        }
        collector.sendLike(userId, eventId);
    }

    @Override
    public List<EventShortDto> getRecommendations(long userId, int maxResults) {
        if (maxResults <= 0) {
            throw new BadRequestException("maxResults must be positive");
        }
        List<Long> ids = analyzer.getRecommendations(userId, maxResults).stream()
                .map(RecommendedEventProto::getEventId)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, Event> publishedById = repository.findAllById(ids).stream()
                .filter(event -> event.getState() == EventState.PUBLISHED)
                .collect(Collectors.toMap(Event::getId, event -> event));
        List<Event> events = ids.stream().map(publishedById::get).filter(Objects::nonNull).toList();
        return toShortDtos(events, loadConfirmedCounts(events).orElseGet(Map::of), eventRatings.load(events));
    }

    private Event getPublishedEvent(Long eventId) {
        Event event = getEventEntity(eventId);
        if (event.getState() != EventState.PUBLISHED) {
            throw new NotFoundException("Event with id " + eventId + " not found");
        }
        return event;
    }

    @Override
    public Event getEventEntity(Long eventId) {
        return repository.findById(eventId)
                .orElseThrow(() -> new NotFoundException("Event with id " + eventId + " was not found"));
    }

    @Override
    public boolean existsById(Long eventId) {
        return repository.existsById(eventId);
    }

    @Override
    public List<Event> findAllByIds(List<Long> eventIds) {
        if (eventIds == null || eventIds.isEmpty()) {
            return List.of();
        }
        return repository.findAllById(eventIds);
    }

    @Override
    public boolean existsByCategoryId(Long id) {
        return repository.existsByCategoryId(id);
    }

    private EventFullDto enrichWithRatingAndRequests(Event event) {
        return enrichWithRatingAndRequests(event, getInitiatorForResponse(event.getInitiatorId()));
    }

    private EventFullDto enrichWithRatingAndRequests(Event event, UserShortDto initiator) {
        EventFullDto dto = mapper.toFullDto(event);
        try {
            dto.setConfirmedRequests(getConfirmedRequestsCount(event));
        } catch (RetryableException | FeignException.FeignServerException exception) {
            log.warn("Не удалось загрузить счётчик заявок для события {}", event.getId(), exception);
            dto.setConfirmedRequests(0L);
        }
        dto.setRating(event.getId() == null ? 0.0 : eventRatings.load(List.of(event)).getOrDefault(event.getId(), 0.0));
        dto.setInitiator(initiator);
        return dto;
    }

    private List<EventShortDto> toShortDtos(List<Event> events, Map<Long, Long> confirmed, Map<Long, Double> ratings) {
        Map<Long, UserShortDto> initiators = eventInitiators.load(events);
        return events.stream()
                .map(event -> toShortDto(event, confirmed, ratings,
                        EventInitiators.display(event.getInitiatorId(), initiators)))
                .toList();
    }

    private EventShortDto toShortDto(Event event, Map<Long, Long> confirmed, Map<Long, Double> ratings,
                                     UserShortDto initiator) {
        EventShortDto dto = mapper.toShortDto(event);
        dto.setConfirmedRequests(confirmed.getOrDefault(event.getId(), 0L));
        dto.setRating(ratings.getOrDefault(event.getId(), 0.0));
        dto.setInitiator(initiator);
        return dto;
    }

    private UserShortDto getInitiatorForResponse(Long initiatorId) {
        try {
            UserDto user = getUserDtoOrThrow(initiatorId);
            return UserShortDto.builder()
                    .id(user.getId())
                    .name(user.getName())
                    .build();
        } catch (RetryableException | FeignException.FeignServerException e) {
            log.warn("Не удалось загрузить имя организатора {}", initiatorId, e);
            return UserShortDto.builder()
                    .id(initiatorId)
                    .name("Имя недоступно")
                    .build();
        }
    }

    private long getConfirmedRequestsCount(Event event) {
        if (event == null || event.getId() == null) {
            return 0L;
        }

        return participationRequestClient.getConfirmedCount(event.getId());
    }

    private Map<Long, Long> getConfirmedRequestsCountForEvents(List<Event> events) {
        if (events == null || events.isEmpty()) {
            return Map.of();
        }

        List<Long> eventIds = events.stream()
                .filter(Objects::nonNull)
                .map(Event::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        if (eventIds.isEmpty()) {
            return Map.of();
        }

        return participationRequestClient.getConfirmedCounts(eventIds);
    }

    private Optional<Map<Long, Long>> loadConfirmedCounts(List<Event> events) {
        try {
            return Optional.of(getConfirmedRequestsCountForEvents(events));
        } catch (RetryableException | FeignException.FeignServerException e) {
            log.warn("Не удалось загрузить счётчики заявок", e);
            return Optional.empty();
        }
    }

    private User getUserEntity(Long userId) {
        UserDto user = getUserDtoOrThrow(userId);
        return new User(user.getId(), user.getEmail(), user.getName());
    }

    private Category getCategoryEntity(Long categoryId) {
        return categoryRepository.findById(categoryId)
                .orElseThrow(() -> new NotFoundException(
                        "Category with id " + categoryId + " was not found"));
    }

    private UserDto getUserDtoOrThrow(Long userId) {
        try {
            return userClient.getEntity(userId);
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("Пользователь с id=" + userId + " не найден");
        }
    }
}
