package com.rpodd.cloudscale.integration;

import com.rpodd.cloudscale.entity.OutboxEvent;
import com.rpodd.cloudscale.entity.OutboxEventStatus;
import com.rpodd.cloudscale.exception.IdempotencyConflictException;
import com.rpodd.cloudscale.repository.EventRepository;
import com.rpodd.cloudscale.repository.OutboxEventRepository;
import com.rpodd.cloudscale.service.EventIngestionResult;
import com.rpodd.cloudscale.service.EventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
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

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        outboxEventRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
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

        assertEquals(1L, outboxEventRepository.count());

        assertPersistedOutbox(
                result.event().getId(),
                EVENT_TYPE,
                payload);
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

        assertEquals(1L, outboxEventRepository.count());

        assertPersistedOutbox(
                first.event().getId(),
                EVENT_TYPE,
                payload);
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

        assertEquals(1L, outboxEventRepository.count());

        var persistedEvent = eventRepository
                .findByIdempotencyKey(IDEMPOTENCY_KEY)
                .orElseThrow();

        assertPersistedOutbox(
                persistedEvent.getId(),
                EVENT_TYPE,
                payload);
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

        assertEquals(1L, outboxEventRepository.count());

        assertPersistedOutbox(
                first.event().getId(),
                EVENT_TYPE,
                originalPayload);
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

        assertEquals(1L, outboxEventRepository.count());

        assertPersistedOutbox(
                first.event().getId(),
                EVENT_TYPE,
                originalPayload);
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

        assertEquals(2L, outboxEventRepository.count());

        assertPersistedOutbox(
                first.event().getId(),
                EVENT_TYPE,
                payload);

        assertPersistedOutbox(
                second.event().getId(),
                EVENT_TYPE,
                payload);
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

        assertEquals(1L, outboxEventRepository.count());

        assertPersistedOutbox(
                first.event().getId(),
                EVENT_TYPE,
                originalPayload);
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

            assertEquals(1L, outboxEventRepository.count());

            assertPersistedOutbox(
                    first.event().getId(),
                    EVENT_TYPE,
                    payload);

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rollsBackEventWhenOutboxPersistenceFails() {

        JsonNode payload = json("""
            {"orderId":123}
            """);

        // Introduce a temporary database constraint
        // that rejects our outbox event type.
        jdbcTemplate.execute("""
            ALTER TABLE outbox_events
            ADD CONSTRAINT chk_test_outbox_failure
            CHECK (event_type <> 'order.created')
            """);

        try {

            assertThrows(
                    DataIntegrityViolationException.class,
                    () -> eventService.ingestEvent(
                            EVENT_TYPE,
                            payload,
                            IDEMPOTENCY_KEY)
            );

            // Neither record should have been committed.
            assertEquals(0L, eventRepository.count());
            assertEquals(0L, outboxEventRepository.count());

            assertTrue(eventRepository
                    .findByIdempotencyKey(IDEMPOTENCY_KEY)
                    .isEmpty());

        } finally {

            // Restore the original database schema.
            jdbcTemplate.execute("""
                ALTER TABLE outbox_events
                DROP CONSTRAINT IF EXISTS chk_test_outbox_failure
                """);
        }

        // Verify that the client can safely retry
        // after the database issue is resolved.
        EventIngestionResult retry = eventService.ingestEvent(
                EVENT_TYPE,
                payload,
                IDEMPOTENCY_KEY);

        assertTrue(retry.created());

        assertEquals(1L, eventRepository.count());
        assertEquals(1L, outboxEventRepository.count());

        assertPersistedOutbox(
                retry.event().getId(),
                EVENT_TYPE,
                payload);
    }

    @Test
    void concurrentConflictingRequestsCreateOnlyOneEventAndOutbox()
            throws Exception {

        JsonNode firstPayload = json("""
            {"orderId":123}
            """);

        JsonNode secondPayload = json("""
            {"orderId":456}
            """);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {

            Future<Boolean> firstRequest = executor.submit(
                    () -> ingestConcurrentRequest(
                            firstPayload, ready, start));

            Future<Boolean> secondRequest = executor.submit(
                    () -> ingestConcurrentRequest(
                            secondPayload, ready, start));

            assertTrue(ready.await(5, TimeUnit.SECONDS));

            start.countDown();

            boolean firstSucceeded =
                    firstRequest.get(15, TimeUnit.SECONDS);

            boolean secondSucceeded =
                    secondRequest.get(15, TimeUnit.SECONDS);

            // Exactly one request succeeds.
            assertNotEquals(firstSucceeded, secondSucceeded);

            assertEquals(1L, eventRepository.count());
            assertEquals(1L, outboxEventRepository.count());

            var persistedEvent = eventRepository
                    .findByIdempotencyKey(IDEMPOTENCY_KEY)
                    .orElseThrow();

            JsonNode winningPayload = firstSucceeded
                    ? firstPayload
                    : secondPayload;

            assertEquals(
                    winningPayload,
                    persistedEvent.getPayload());

            assertPersistedOutbox(
                    persistedEvent.getId(),
                    EVENT_TYPE,
                    winningPayload);

        } finally {
            executor.shutdownNow();
        }
    }

    private boolean ingestConcurrentRequest(
            JsonNode payload,
            CountDownLatch ready,
            CountDownLatch start) throws InterruptedException {

        ready.countDown();

        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException(
                    "Timed out waiting to start request");
        }

        try {

            EventIngestionResult result = eventService.ingestEvent(
                    EVENT_TYPE,
                    payload,
                    IDEMPOTENCY_KEY);

            assertTrue(result.created());

            return true;

        } catch (IdempotencyConflictException exception) {

            return false;
        }
    }

    private static JsonNode json(String value) {
        return OBJECT_MAPPER.readTree(value);
    }

    //helper method to assert that an OutboxEvent has been persisted correctly
    private void assertPersistedOutbox(
            UUID eventId,
            String eventType,
            JsonNode payload) {

        OutboxEvent outboxEvent = outboxEventRepository
                .findByEventId(eventId)
                .orElseThrow();

        assertAll(
                () -> assertNotNull(outboxEvent.getId()),
                () -> assertEquals(eventId, outboxEvent.getEventId()),
                () -> assertEquals(eventType, outboxEvent.getEventType()),
                () -> assertEquals(payload, outboxEvent.getPayload()),
                () -> assertEquals(
                        OutboxEventStatus.PENDING,
                        outboxEvent.getStatus()),
                () -> assertNotNull(outboxEvent.getCreatedAt()),
                () -> assertNull(outboxEvent.getPublishedAt()),
                () -> assertEquals(0, outboxEvent.getRetryCount())
        );
    }
}
