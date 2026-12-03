package ru.yandex.practicum.event.management.events.controller;

import io.grpc.Status;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.yandex.practicum.common.dto.EventShortDto;
import ru.yandex.practicum.common.exception.controller.ErrorHandler;
import ru.yandex.practicum.event.management.controller.event.PublicEventController;
import ru.yandex.practicum.event.management.events.service.EventService;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = PublicEventController.class,
        properties = {
                "spring.cloud.config.enabled=false",
                "eureka.client.enabled=false"
        }
)
@ContextConfiguration(classes = {PublicEventController.class, ErrorHandler.class})
public class PublicEventControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventService eventService;

    @Test
    void getEvents_shouldReturnListOfEvents() throws Exception {
        List<EventShortDto> events = List.of(createEventShortDto());

        when(eventService.getPublicEvents(
                isNull(), isNull(), isNull(), isNull(), isNull(),
                eq(false), isNull(), eq(0), eq(10)
        )).thenReturn(events);

        mockMvc.perform(get("/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1L));
    }

    @Test
    void getEvents_withFilters_shouldReturnFilteredEvents() throws Exception {
        List<EventShortDto> events = List.of(createEventShortDto());

        when(eventService.getPublicEvents(
                eq("test"), eq(List.of(1L)), eq(true), any(), any(),
                eq(false), eq("EVENT_DATE"), eq(0), eq(10)
        )).thenReturn(events);

        mockMvc.perform(get("/events")
                        .param("text", "test")
                        .param("categories", "1")
                        .param("paid", "true")
                        .param("sort", "EVENT_DATE"))
                .andExpect(status().isOk());
    }

    @Test
    void getEvent_shouldReturnEvent() throws Exception {
        Long eventId = 1L;

        mockMvc.perform(get("/events/{id}", eventId).header("X-EWM-USER-ID", 2L))
                .andExpect(status().isOk());
    }

    @Test
    void publicEventRequiresAValidViewerHeader() throws Exception {
        mockMvc.perform(get("/events/1")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/events/1").header("X-EWM-USER-ID", 0)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/events/1").header("X-EWM-USER-ID", "invalid")).andExpect(status().isBadRequest());
    }

    @Test
    void supportsRecommendationAndLikeEndpoints() throws Exception {
        when(eventService.getRecommendations(2L, 3)).thenReturn(List.of(createEventShortDto()));
        mockMvc.perform(get("/events/recommendations").header("X-EWM-USER-ID", 2L).param("maxResults", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1L));
        mockMvc.perform(put("/events/1/like").header("X-EWM-USER-ID", 2L)).andExpect(status().isOk());
        verify(eventService).likeEvent(1L, 2L);
    }

    @Test
    void likeReturnsServiceUnavailableWhenCollectorDoesNotConfirmPublication() throws Exception {
        doThrow(Status.UNAVAILABLE.asRuntimeException()).when(eventService).likeEvent(1L, 2L);

        mockMvc.perform(put("/events/1/like").header("X-EWM-USER-ID", 2L))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void likeReturnsBadGatewayWhenCollectorReportsAnInternalError() throws Exception {
        doThrow(Status.INTERNAL.asRuntimeException()).when(eventService).likeEvent(1L, 2L);

        mockMvc.perform(put("/events/1/like").header("X-EWM-USER-ID", 2L))
                .andExpect(status().isBadGateway());
    }

    private EventShortDto createEventShortDto() {
        EventShortDto dto = new EventShortDto();
        dto.setId(1L);
        dto.setAnnotation("Тестовое событие");
        dto.setTitle("Тестовое событие");
        dto.setPaid(false);
        dto.setEventDate(LocalDateTime.now().plusDays(5));
        return dto;
    }
}
