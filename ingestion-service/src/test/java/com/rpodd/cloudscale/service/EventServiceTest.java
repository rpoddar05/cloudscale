
package com.rpodd.cloudscale.service;

import com.rpodd.cloudscale.entity.Event;
import com.rpodd.cloudscale.exception.EventNotFoundException;
import com.rpodd.cloudscale.exception.IdempotencyConflictException;
import com.rpodd.cloudscale.repository.EventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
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
