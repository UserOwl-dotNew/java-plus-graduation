package ru.yandex.practicum.management.participation.requests.service;

import ru.yandex.practicum.management.participation.requests.dto.EventRequestStatusUpdateRequest;
import ru.yandex.practicum.management.participation.requests.dto.EventRequestStatusUpdateResult;
import ru.yandex.practicum.management.participation.requests.dto.ParticipationRequestDto;

import java.util.List;
import java.util.Map;

/**
 * Сервис для управления запросами пользователей на участие в событиях.
 * Предоставляет методы для получения, создания, отмены и изменения статуса запросов.
 */
public interface ParticipationRequestService {

    /**
     * Получение всех запросов пользователя.
     *
     * @param userId идентификатор пользователя
     * @return список запросов на участие
     */
    List<ParticipationRequestDto> getUserRequesters(Long userId);

    /**
     * Создание запроса на участие в событии.
     *
     * @param userId  идентификатор пользователя
     * @param eventId идентификатор события
     * @return созданный запрос
     */
    ParticipationRequestDto addRequest(Long userId, Long eventId);

    /**
     * Отмена запроса на участие.
     *
     * @param userId    идентификатор пользователя
     * @param requestId идентификатор запроса
     * @return отмененный запрос
     */
    ParticipationRequestDto cancelRequest(Long userId, Long requestId);

    /**
     * Получение всех запросов для события инициатора.
     *
     * @param userId  идентификатор пользователя-инициатора
     * @param eventId идентификатор события
     * @return список запросов на участие
     */
    List<ParticipationRequestDto> getEventRequests(Long userId, Long eventId);

    /**
     * Изменение статуса запросов на участие в событии (подтверждение/отклонение).
     *
     * @param userId        идентификатор пользователя-инициатора
     * @param eventId       идентификатор события
     * @param updateRequest запрос с новыми статусами для заявок
     * @return результат обновления статусов заявок
     */
    EventRequestStatusUpdateResult updateRequestStatus(Long userId, Long eventId,
                                                       EventRequestStatusUpdateRequest updateRequest);

    long getConfirmedCount(Long eventId);

    Map<Long, Long> getConfirmedCounts(List<Long> ids);
}