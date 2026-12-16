
package com.rpodd.cloudscale.service;

import com.rpodd.cloudscale.entity.Event;
import com.rpodd.cloudscale.entity.OutboxEvent;
import com.rpodd.cloudscale.entity.OutboxEventStatus;
import com.rpodd.cloudscale.exception.EventNotFoundException;
import com.rpodd.cloudscale.exception.IdempotencyConflictException;
import com.rpodd.cloudscale.repository.EventRepository;
import com.rpodd.cloudscale.repository.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventServiceTest {

    private static final ObjectMapper OBJECT_MAPPER =
            new ObjectMapper();

    private static final String IDEMPOTENCY_KEY = "test-key-101";
    private static final String EVENT_TYPE = "order.created";

    @Mock
    private EventRepository eventRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @InjectMocks
    private EventService eventService;

    @Test
    void createsNewEventWhenIdempotencyKeyDoesNotExist() {

        // Arrange
        JsonNode payload = json("{\"orderId\":123}");

        Event event = new Event(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        mockInsert(EVENT_TYPE, payload, 1);

        when(eventRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(event));

        // Act
        EventIngestionResult result = eventService.ingestEvent(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        // Assert
        assertTrue(result.created());
        assertSame(event, result.event());

        verifyIngestionInteractions(EVENT_TYPE, payload);

        verify(eventRepository, never())
                .hasMatchingPayload(anyString(), anyString());

        // Verify outbox creation
        ArgumentCaptor<OutboxEvent> captor =
                ArgumentCaptor.forClass(OutboxEvent.class);

        verify(outboxEventRepository, times(1))
                .save(captor.capture());

        OutboxEvent outboxEvent = captor.getValue();

        assertAll(
                () -> assertNotNull(outboxEvent.getId()),
                () -> assertEquals(event.getId(), outboxEvent.getEventId()),
                () -> assertEquals(EVENT_TYPE, outboxEvent.getEventType()),
                () -> assertEquals(payload, outboxEvent.getPayload()),
                () -> assertEquals(OutboxEventStatus.PENDING,
                        outboxEvent.getStatus()),
                () -> assertNotNull(outboxEvent.getCreatedAt()),
                () -> assertNull(outboxEvent.getPublishedAt()),
                () -> assertEquals(0, outboxEvent.getRetryCount())
        );
    }

    @Test
    void returnsExistingEventForIdempotentRetry() {

        // Arrange
        JsonNode payload = json("{\"orderId\":123}");
        JsonNode existingPayload = json("{\"orderId\":123}");

        Event existingEvent = new Event(
                EVENT_TYPE, existingPayload, IDEMPOTENCY_KEY);

        mockInsert(EVENT_TYPE, payload, 0);

        when(eventRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existingEvent));

        when(eventRepository.hasMatchingPayload(
                IDEMPOTENCY_KEY, payload.toString()))
                .thenReturn(true);

        // Act
        EventIngestionResult result = eventService.ingestEvent(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        // Assert
        assertFalse(result.created());
        assertSame(existingEvent, result.event());

        verifyIngestionInteractions(EVENT_TYPE, payload);
        verify(eventRepository).hasMatchingPayload(
                IDEMPOTENCY_KEY, payload.toString());
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void throwsConflictWhenEventTypeIsDifferent() {

        // Arrange
        String incomingEventType = "order.cancelled";
        JsonNode payload = json("{\"orderId\":123}");

        Event existingEvent = new Event(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        mockInsert(incomingEventType, payload, 0);

        when(eventRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existingEvent));

        // Act and Assert
        assertThrows(
                IdempotencyConflictException.class,
                () -> eventService.ingestEvent(
                        incomingEventType, payload, IDEMPOTENCY_KEY)
        );

        verifyIngestionInteractions(incomingEventType, payload);

        // Event type mismatch short-circuits the payload comparison.
        verify(eventRepository, never())
                .hasMatchingPayload(anyString(), anyString());
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void throwsConflictWhenPayloadIsDifferent() {

        // Arrange
        JsonNode existingPayload = json("{\"orderId\":123}");
        JsonNode incomingPayload = json("{\"orderId\":456}");

        Event existingEvent = new Event(
                EVENT_TYPE, existingPayload, IDEMPOTENCY_KEY);

        mockInsert(EVENT_TYPE, incomingPayload, 0);

        when(eventRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existingEvent));

        when(eventRepository.hasMatchingPayload(
                IDEMPOTENCY_KEY, incomingPayload.toString()))
                .thenReturn(false);

        // Act and Assert
        assertThrows(
                IdempotencyConflictException.class,
                () -> eventService.ingestEvent(
                        EVENT_TYPE, incomingPayload, IDEMPOTENCY_KEY)
        );

        verifyIngestionInteractions(EVENT_TYPE, incomingPayload);
        verify(eventRepository).hasMatchingPayload(
                IDEMPOTENCY_KEY, incomingPayload.toString());
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void acceptsRetryWhenJsonFieldOrderIsDifferent() {

        // Arrange
        JsonNode existingPayload = json("""
                {"orderId":123,"amount":250}
                """);

        JsonNode incomingPayload = json("""
                {"amount":250,"orderId":123}
                """);

        Event existingEvent = new Event(
                EVENT_TYPE, existingPayload, IDEMPOTENCY_KEY);

        mockInsert(EVENT_TYPE, incomingPayload, 0);

        when(eventRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existingEvent));

        when(eventRepository.hasMatchingPayload(
                IDEMPOTENCY_KEY, incomingPayload.toString()))
                .thenReturn(true);

        // Act
        EventIngestionResult result = eventService.ingestEvent(
                EVENT_TYPE, incomingPayload, IDEMPOTENCY_KEY);

        // Assert
        assertFalse(result.created());
        assertSame(existingEvent, result.event());

        verifyIngestionInteractions(EVENT_TYPE, incomingPayload);
        verify(eventRepository).hasMatchingPayload(
                IDEMPOTENCY_KEY, incomingPayload.toString());
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void acceptsRetryWhenJsonNumbersAreEquivalent() {

        // Arrange
        JsonNode existingPayload = json("""
                {"amount":100}
                """);

        JsonNode retryPayload = json("""
                {"amount":1e2}
                """);

        Event existingEvent = new Event(
                EVENT_TYPE, existingPayload, IDEMPOTENCY_KEY);

        mockInsert(EVENT_TYPE, retryPayload, 0);

        when(eventRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existingEvent));

        when(eventRepository.hasMatchingPayload(
                IDEMPOTENCY_KEY, retryPayload.toString()))
                .thenReturn(true);

        // Act
        EventIngestionResult result = eventService.ingestEvent(
                EVENT_TYPE, retryPayload, IDEMPOTENCY_KEY);

        // Assert
        assertFalse(result.created());
        assertSame(existingEvent, result.event());

        verifyIngestionInteractions(EVENT_TYPE, retryPayload);
        verify(eventRepository).hasMatchingPayload(
                IDEMPOTENCY_KEY, retryPayload.toString());
        verifyNoInteractions(outboxEventRepository);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void throwsIllegalStateWhenEventIsMissingAfterInsertionAttempt(
            int insertedRows) {

        // Arrange
        JsonNode payload = json("{\"orderId\":123}");

        mockInsert(EVENT_TYPE, payload, insertedRows);

        when(eventRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.empty());

        // Act and Assert
        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> eventService.ingestEvent(
                        EVENT_TYPE, payload, IDEMPOTENCY_KEY)
        );

        assertEquals(
                "Event not found after insertion attempt",
                exception.getMessage()
        );

        verifyIngestionInteractions(EVENT_TYPE, payload);
        verify(eventRepository, never())
                .hasMatchingPayload(anyString(), anyString());
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void returnsEventWhenEventIdExists() {

        // Arrange
        UUID eventId = UUID.randomUUID();
        JsonNode payload = json("{\"orderId\":123}");

        Event event = new Event(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        when(eventRepository.findById(eventId))
                .thenReturn(Optional.of(event));

        // Act
        Event result = eventService.getEventById(eventId);

        // Assert
        assertSame(event, result);

        verify(eventRepository).findById(eventId);
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void throwsEventNotFoundWhenEventIdDoesNotExist() {

        // Arrange
        UUID eventId = UUID.randomUUID();

        when(eventRepository.findById(eventId))
                .thenReturn(Optional.empty());

        // Act and Assert
        EventNotFoundException exception = assertThrows(
                EventNotFoundException.class,
                () -> eventService.getEventById(eventId)
        );

        assertEquals(
                "Event not found with ID: " + eventId,
                exception.getMessage()
        );

        verify(eventRepository).findById(eventId);
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void propagatesExceptionWhenOutboxPersistenceFails() {

        // Arrange
        JsonNode payload = json("{\"orderId\":123}");

        Event event = new Event(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        mockInsert(EVENT_TYPE, payload, 1);

        when(eventRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(event));

        DataIntegrityViolationException persistenceException =
                new DataIntegrityViolationException(
                        "Outbox persistence failed");

        when(outboxEventRepository.save(any(OutboxEvent.class)))
                .thenThrow(persistenceException);

        // Act and Assert
        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> eventService.ingestEvent(
                        EVENT_TYPE, payload, IDEMPOTENCY_KEY)
        );

        assertSame(persistenceException, exception);

        verifyIngestionInteractions(EVENT_TYPE, payload);

        verify(outboxEventRepository, times(1))
                .save(any(OutboxEvent.class));

        verify(eventRepository, never())
                .hasMatchingPayload(anyString(), anyString());
    }


    // Helper methods

    private static JsonNode json(String value) {
        return OBJECT_MAPPER.readTree(value);
    }

    private void mockInsert(
            String eventType,
            JsonNode payload,
            int insertedRows) {

        when(eventRepository.insertIfAbsent(
                any(UUID.class),
                eq(eventType),
                eq(payload.toString()),
                any(OffsetDateTime.class),
                eq(IDEMPOTENCY_KEY)))
                .thenReturn(insertedRows);
    }

    private void verifyIngestionInteractions(
            String eventType,
            JsonNode payload) {

        verify(eventRepository).insertIfAbsent(
                any(UUID.class),
                eq(eventType),
                eq(payload.toString()),
                any(OffsetDateTime.class),
                eq(IDEMPOTENCY_KEY));

        verify(eventRepository)
                .findByIdempotencyKey(IDEMPOTENCY_KEY);
    }
}
