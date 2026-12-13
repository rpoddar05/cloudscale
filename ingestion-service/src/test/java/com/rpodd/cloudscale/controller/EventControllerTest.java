package com.rpodd.cloudscale.controller;

import com.rpodd.cloudscale.entity.Event;
import com.rpodd.cloudscale.exception.EventNotFoundException;
import com.rpodd.cloudscale.service.EventIngestionResult;
import com.rpodd.cloudscale.service.EventService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import java.util.stream.Stream;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import com.rpodd.cloudscale.exception.IdempotencyConflictException;

@WebMvcTest(EventController.class)
class EventControllerTest {

    private static final String EVENTS_URL = "/api/v1/events";
    private static final String IDEMPOTENCY_KEY = "event-controller-test-key";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventService eventService;

    @ParameterizedTest(name = "returns 400 for {0}")
    @MethodSource("invalidRequests")
    void returnsStructuredValidationErrorWithoutCallingEventService(
            String description,
            String requestBody,
            String field,
            String expectedFieldMessage) throws Exception {
        mockMvc.perform(post(EVENTS_URL)
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("Request validation failed"))
                .andExpect(jsonPath("$.path").value(EVENTS_URL))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors." + field).value(expectedFieldMessage));

        verifyNoInteractions(eventService);
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("a missing payload (Java null)", "{\"eventType\":\"order.created\"}",
                        "payload", "Payload is required"),
                Arguments.of("a JSON null payload", """
                        {"eventType":"order.created","payload":null}
                        """, "payload", "Payload must be a non-empty JSON object"),
                Arguments.of("an empty object payload", """
                        {"eventType":"order.created","payload":{}}
                        """, "payload", "Payload must be a non-empty JSON object"),
                Arguments.of("an empty array payload", """
                        {"eventType":"order.created","payload":[]}
                        """, "payload", "Payload must be a non-empty JSON object"),
                Arguments.of("a non-empty array payload", """
                        {"eventType":"order.created","payload":[1]}
                        """, "payload", "Payload must be a non-empty JSON object"),
                Arguments.of("a string payload", """
                        {"eventType":"order.created","payload":"text"}
                        """, "payload", "Payload must be a non-empty JSON object"),
                Arguments.of("a numeric payload", """
                        {"eventType":"order.created","payload":42}
                        """, "payload", "Payload must be a non-empty JSON object"),
                Arguments.of("a boolean payload", """
                        {"eventType":"order.created","payload":true}
                        """, "payload", "Payload must be a non-empty JSON object"),
                Arguments.of("an event type longer than 100 characters",
                        requestBody("a".repeat(101), "{\"orderId\":123}"),
                        "eventType", "Event type cannot exceed 100 characters"),
                Arguments.of("a blank event type", """
                        {"eventType":" ","payload":{"orderId":123}}
                        """, "eventType", "Event type is required"),
                Arguments.of("a missing event type", """
                        {"payload":{"orderId":123}}
                        """, "eventType", "Event type is required"),
                Arguments.of("an empty event type", """
                        {"eventType":"","payload":{"orderId":123}}
                        """, "eventType", "Event type is required"),
                Arguments.of("a null event type", """
                        {"eventType":null,"payload":{"orderId":123}}
                        """, "eventType", "Event type is required")
        );
    }

    @Test
    void returnsStructuredErrorForMalformedJsonWithoutCallingEventService() throws Exception {
        mockMvc.perform(post(EVENTS_URL)
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventType":"order.created","payload":{"orderId":}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST_BODY"))
                .andExpect(jsonPath("$.message").value("Request body is missing or invalid"))
                .andExpect(jsonPath("$.path").value(EVENTS_URL))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors").isEmpty());

        verifyNoInteractions(eventService);
    }

    @Test
    void returnsStructuredErrorForMissingRequestBodyWithoutCallingEventService() throws Exception {
        mockMvc.perform(post(EVENTS_URL)
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST_BODY"))
                .andExpect(jsonPath("$.message").value("Request body is missing or invalid"))
                .andExpect(jsonPath("$.path").value(EVENTS_URL))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors").isEmpty());

        verifyNoInteractions(eventService);
    }

    @Test
    void createsEventForValidRequest() throws Exception {
        String eventType = "order.created";
        JsonNode payload = json("{\"orderId\":123}");

        assertAcceptedRequest(
                eventType,
                requestBody(eventType, "{\"orderId\":123}"),
                payload
        );
    }

    @Test
    void acceptsEventTypeAt100CharacterLimit() throws Exception {
        String eventType = "a".repeat(100);
        JsonNode payload = json("{\"orderId\":123}");

        assertAcceptedRequest(
                eventType,
                requestBody(eventType, "{\"orderId\":123}"),
                payload
        );
    }

    private void assertAcceptedRequest(String eventType, String body, JsonNode payload)
            throws Exception {
        UUID eventId = UUID.randomUUID();

        Event response = new Event(eventType, payload, IDEMPOTENCY_KEY);
        when(eventService.ingestEvent(eventType, payload, IDEMPOTENCY_KEY))
                .thenReturn(new EventIngestionResult(response, true));

        ReflectionTestUtils.setField(response, "id", eventId);
        mockMvc.perform(post(EVENTS_URL)
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.eventType").value(eventType))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.payload.orderId").value(123))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.processedAt").hasJsonPath())
                .andExpect(jsonPath("$.processedAt").value(
                        org.hamcrest.Matchers.nullValue()));

        verify(eventService).ingestEvent(eventType, payload, IDEMPOTENCY_KEY);
    }

    private static String requestBody(String eventType, String payload) {
        return "{\"eventType\":\"" + eventType + "\",\"payload\":" + payload + "}";
    }

    private static JsonNode json(String value) {
        return OBJECT_MAPPER.readTree(value);
    }

    @Test
    void getEventById_returnsEvent() throws Exception {
        UUID eventId = UUID.randomUUID();
        String eventType = "order.created";
        JsonNode payload = json("{\"orderId\":123}");

        Event event = new Event(eventType, payload, IDEMPOTENCY_KEY);
        ReflectionTestUtils.setField(event, "id", eventId);

        when(eventService.getEventById(eventId)).thenReturn(event);

        mockMvc.perform(get(EVENTS_URL + "/" + eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.eventType").value(eventType))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.payload.orderId").value(123))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.processedAt").hasJsonPath())
                .andExpect(jsonPath("$.processedAt").value(
                        org.hamcrest.Matchers.nullValue()));

        verify(eventService).getEventById(eventId);
    }

    @Test
    void getEventById_returns404WhenEventDoesNotExist()
            throws Exception {

        UUID eventId = UUID.randomUUID();

        when(eventService.getEventById(eventId))
                .thenThrow(new EventNotFoundException(eventId));

        mockMvc.perform(get(EVENTS_URL + "/{eventId}", eventId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"))
                .andExpect(jsonPath("$.message")
                        .value("Event not found with ID: " + eventId))
                .andExpect(jsonPath("$.path")
                        .value(EVENTS_URL + "/" + eventId))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors").isEmpty());

        verify(eventService).getEventById(eventId);
    }

    @Test
    void getEventById_returns400ForInvalidUuid()
            throws Exception {

        mockMvc.perform(get(EVENTS_URL + "/{eventId}", "abc123"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"))
                .andExpect(jsonPath("$.message")
                        .value("Invalid value for parameter: eventId"))
                .andExpect(jsonPath("$.path")
                        .value(EVENTS_URL + "/abc123"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors.eventId")
                        .value("Invalid parameter format"));

        verifyNoInteractions(eventService);
    }

    @Test
    void returns400WhenIdempotencyKeyIsMissing() throws Exception {
        mockMvc.perform(post(EVENTS_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody("order.created", "{\"orderId\":123}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code")
                        .value("MISSING_REQUEST_HEADER"))
                .andExpect(jsonPath("$.message")
                        .value("Required request header is missing"))
                .andExpect(jsonPath("$.path").value(EVENTS_URL))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors['Idempotency-Key']")
                        .value("Header is required"));

        verifyNoInteractions(eventService);
    }

    @ParameterizedTest(name = "returns 400 for {0}")
    @MethodSource("invalidIdempotencyKeys")
    void returns400ForInvalidIdempotencyKey(
            String description,
            String idempotencyKey,
            String expectedMessage) throws Exception {

        mockMvc.perform(post(EVENTS_URL)
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody(
                                "order.created",
                                "{\"orderId\":123}"
                        )))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message")
                        .value("Request validation failed"))
                .andExpect(jsonPath("$.path").value(EVENTS_URL))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors['Idempotency-Key']")
                        .value(expectedMessage));

        verifyNoInteractions(eventService);
    }

    static Stream<Arguments> invalidIdempotencyKeys() {
        return Stream.of(
                Arguments.of(
                        "an empty idempotency key",
                        "",
                        "Idempotency-Key is required"
                ),
                Arguments.of(
                        "a whitespace-only idempotency key",
                        "   ",
                        "Idempotency-Key is required"
                ),
                Arguments.of(
                        "an oversized idempotency key",
                        "a".repeat(256),
                        "Idempotency key cannot exceed 255 characters"
                )
        );
    }

    @Test
    void acceptsIdempotencyKeyAt255CharacterLimit() throws Exception {

        String idempotencyKey = "a".repeat(255);
        String eventType = "order.created";
        JsonNode payload = json("{\"orderId\":123}");

        UUID eventId = UUID.randomUUID();

        Event event = new Event(eventType, payload, idempotencyKey);
        ReflectionTestUtils.setField(event, "id", eventId);
        when(eventService.ingestEvent(eventType, payload, idempotencyKey))
                .thenReturn(new EventIngestionResult(event, true));

        mockMvc.perform(post(EVENTS_URL)
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody(eventType, "{\"orderId\":123}")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.eventType").value(eventType))
                .andExpect(jsonPath("$.status").value("RECEIVED"));

        verify(eventService).ingestEvent(eventType, payload, idempotencyKey);
    }

    @Test
    void returns200ForIdempotentRetry() throws Exception {
        String eventType = "order.created";
        JsonNode payload = json("{\"orderId\":123}");

        UUID eventId = UUID.randomUUID();

        Event event = new Event(eventType, payload, IDEMPOTENCY_KEY);
        ReflectionTestUtils.setField(event, "id", eventId);

        when(eventService.ingestEvent(eventType, payload, IDEMPOTENCY_KEY))
                .thenReturn(new EventIngestionResult(event, false));

        mockMvc.perform(post(EVENTS_URL)
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody(eventType, "{\"orderId\":123}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.eventType").value(eventType))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.payload.orderId").value(123))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.processedAt").hasJsonPath())
                .andExpect(jsonPath("$.processedAt").value(
                        org.hamcrest.Matchers.nullValue()));


        verify(eventService).ingestEvent(eventType, payload, IDEMPOTENCY_KEY);
    }

    @Test
    void returns409ForIdempotencyConflict() throws Exception {

        String eventType = "order.created";
        JsonNode payload = json("{\"orderId\":456}");

        IdempotencyConflictException exception =
                new IdempotencyConflictException(IDEMPOTENCY_KEY);

        when(eventService.ingestEvent(
                eventType, payload, IDEMPOTENCY_KEY))
                .thenThrow(exception);

        mockMvc.perform(post(EVENTS_URL)
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody(
                                eventType, "{\"orderId\":456}")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code")
                        .value("IDEMPOTENCY_CONFLICT"))
                .andExpect(jsonPath("$.message")
                        .value(exception.getMessage()))
                .andExpect(jsonPath("$.path").value(EVENTS_URL))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors").isEmpty());

        verify(eventService).ingestEvent(
                eventType, payload, IDEMPOTENCY_KEY);
    }
}
