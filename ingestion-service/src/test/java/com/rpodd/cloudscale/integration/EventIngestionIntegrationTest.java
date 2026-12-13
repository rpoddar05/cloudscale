package com.rpodd.cloudscale.integration;

import com.rpodd.cloudscale.exception.IdempotencyConflictException;
import com.rpodd.cloudscale.repository.EventRepository;
import com.rpodd.cloudscale.service.EventIngestionResult;
import com.rpodd.cloudscale.service.EventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class EventIngestionIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16");

    private static final ObjectMapper OBJECT_MAPPER =
            new ObjectMapper();

    private static final String EVENT_TYPE = "order.created";
    private static final String IDEMPOTENCY_KEY = "integration-key";

    @Autowired
    private EventService eventService;

    @Autowired
    private EventRepository eventRepository;

    @BeforeEach
    void cleanDatabase() {
        eventRepository.deleteAllInBatch(); //It clears previous test data so one test doesn't affect another.
    }

    @Test
    void createsAndPersistsNewEvent() {

        JsonNode payload = json("""
                {"orderId":123,"amount":250}
                """);

        EventIngestionResult result = eventService.ingestEvent(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        assertTrue(result.created());
        assertNotNull(result.event().getId());
        assertEquals("RECEIVED", result.event().getStatus());
        assertEquals(EVENT_TYPE, result.event().getEventType());
        assertEquals(payload, result.event().getPayload());
        assertEquals(1L, eventRepository.count());

        var persistedEvent = eventRepository
                .findById(result.event().getId())
                .orElseThrow();

        assertEquals(IDEMPOTENCY_KEY,
                persistedEvent.getIdempotencyKey());
        assertEquals(payload, persistedEvent.getPayload());
    }

    @Test
    void identicalRetryReturnsSameEvent() {

        JsonNode payload = json("""
                {"orderId":123}
                """);

        EventIngestionResult first = eventService.ingestEvent(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        EventIngestionResult retry = eventService.ingestEvent(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        assertTrue(first.created());
        assertFalse(retry.created());

        assertEquals(first.event().getId(),
                retry.event().getId());

        assertEquals(1L, eventRepository.count());
    }

    @Test
    void rejectsSameKeyWithDifferentEventType() {

        JsonNode payload = json("""
                {"orderId":123}
                """);

        eventService.ingestEvent(
                EVENT_TYPE, payload, IDEMPOTENCY_KEY);

        assertThrows(
                IdempotencyConflictException.class,
                () -> eventService.ingestEvent(
                        "order.cancelled",
                        payload,
                        IDEMPOTENCY_KEY)
        );

        assertEquals(1L, eventRepository.count());
    }

    @Test
    void rejectsSameKeyWithDifferentPayload() {

        JsonNode originalPayload = json("""
                {"orderId":123}
                """);

        JsonNode differentPayload = json("""
                {"orderId":456}
                """);

        EventIngestionResult first = eventService.ingestEvent(
                EVENT_TYPE, originalPayload, IDEMPOTENCY_KEY);

        assertThrows(
                IdempotencyConflictException.class,
                () -> eventService.ingestEvent(
                        EVENT_TYPE,
                        differentPayload,
                        IDEMPOTENCY_KEY)
        );

        assertEquals(1L, eventRepository.count());

        var persistedEvent = eventRepository
                .findById(first.event().getId())
                .orElseThrow();

        assertEquals(originalPayload, persistedEvent.getPayload());
    }

    @Test
    void acceptsRetryWithDifferentJsonFieldOrder() {

        JsonNode originalPayload = json("""
                {"orderId":123,"amount":250}
                """);

        JsonNode reorderedPayload = json("""
                {"amount":250,"orderId":123}
                """);

        EventIngestionResult first = eventService.ingestEvent(
                EVENT_TYPE, originalPayload, IDEMPOTENCY_KEY);

        EventIngestionResult retry = eventService.ingestEvent(
                EVENT_TYPE, reorderedPayload, IDEMPOTENCY_KEY);

        assertFalse(retry.created());

        assertEquals(first.event().getId(),
                retry.event().getId());

        assertEquals(1L, eventRepository.count());
    }

    @Test
    void differentIdempotencyKeysCreateIndependentEvents() {

        JsonNode payload = json("""
                {"orderId":123}
                """);

        EventIngestionResult first = eventService.ingestEvent(
                EVENT_TYPE, payload, "key-1");

        EventIngestionResult second = eventService.ingestEvent(
                EVENT_TYPE, payload, "key-2");

        assertTrue(first.created());
        assertTrue(second.created());

        assertNotEquals(first.event().getId(),
                second.event().getId());

        assertEquals(2L, eventRepository.count());
    }

    @Test
    void acceptsRetryWhenJsonNumbersAreEquivalent() {
        JsonNode originalPayload = json("""
            {"amount": 100}
            """);

        JsonNode retryPayload = json("""
            {"amount": 1e2}
            """);

        EventIngestionResult first = eventService.ingestEvent(
                EVENT_TYPE, originalPayload, IDEMPOTENCY_KEY);

        EventIngestionResult retry = eventService.ingestEvent(
                EVENT_TYPE, retryPayload, IDEMPOTENCY_KEY);

        assertTrue(first.created());
        assertFalse(retry.created());
        assertEquals(first.event().getId(), retry.event().getId());

        assertEquals(1, eventRepository.count());
    }

    @Test
    void concurrentIdenticalRequestsCreateOnlyOneEvent() throws Exception {

        JsonNode payload = json("""
            {"orderId": 123, "amount": 250}
            """);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<EventIngestionResult> firstRequest =
                    executor.submit(() -> {
                        ready.countDown();

                        if (!start.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start first request");
                        }

                        return eventService.ingestEvent(
                                EVENT_TYPE, payload, IDEMPOTENCY_KEY);
                    });

            Future<EventIngestionResult> secondRequest =
                    executor.submit(() -> {
                        ready.countDown();

                        if (!start.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start second request");
                        }

                        return eventService.ingestEvent(
                                EVENT_TYPE, payload, IDEMPOTENCY_KEY);
                    });

            // Wait until both threads are ready.
            assertTrue(ready.await(5, TimeUnit.SECONDS));

            // Release both requests together.
            start.countDown();

            EventIngestionResult first =
                    firstRequest.get(15, TimeUnit.SECONDS);

            EventIngestionResult second =
                    secondRequest.get(15, TimeUnit.SECONDS);

            // Exactly one request should create the event.
            assertNotEquals(first.created(), second.created());

            // Both requests must receive the same event.
            assertEquals(
                    first.event().getId(),
                    second.event().getId()
            );

            // Only one row should exist.
            assertEquals(1L, eventRepository.count());

        } finally {
            executor.shutdownNow();
        }
    }

    private static JsonNode json(String value) {
        return OBJECT_MAPPER.readTree(value);
    }
}
