package com.rpodd.cloudscale.controller;

import com.rpodd.cloudscale.entity.Event;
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

@WebMvcTest(EventController.class)
class EventControllerTest {

    private static final String EVENTS_URL = "/api/v1/events";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventService eventService;

    @ParameterizedTest(name = "returns 400 for {0}")
    @MethodSource("invalidRequests")
    void rejectsInvalidRequestsWithoutCallingEventService(String description, String requestBody)
            throws Exception {
        mockMvc.perform(post(EVENTS_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(eventService);
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("a missing payload (Java null)", "{\"eventType\":\"order.created\"}"),
                Arguments.of("a JSON null payload", """
                        {"eventType":"order.created","payload":null}
                        """),
                Arguments.of("an empty object payload", """
                        {"eventType":"order.created","payload":{}}
                        """),
                Arguments.of("an empty array payload", """
                        {"eventType":"order.created","payload":[]}
                        """),
                Arguments.of("a non-empty array payload", """
                        {"eventType":"order.created","payload":[1]}
                        """),
                Arguments.of("a string payload", """
                        {"eventType":"order.created","payload":"text"}
                        """),
                Arguments.of("a numeric payload", """
                        {"eventType":"order.created","payload":42}
                        """),
                Arguments.of("a boolean payload", """
                        {"eventType":"order.created","payload":true}
                        """),
                Arguments.of("a malformed JSON body", """
                        {"eventType":"order.created","payload":{"orderId":}}
                        """),
                Arguments.of("an event type longer than 100 characters",
                        requestBody("a".repeat(101), "{\"orderId\":123}")),
                Arguments.of("a blank event type", """
                        {"eventType":" ","payload":{"orderId":123}}
                        """),
                Arguments.of("a missing event type", """
                        {"payload":{"orderId":123}}
                        """),

                Arguments.of("an empty event type", """
                        {"eventType":"","payload":{"orderId":123}}
                        """),

                Arguments.of("a null event type", """
                        {"eventType":null,"payload":{"orderId":123}}
                        """)
        );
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

        Event response = new Event(eventType, payload);
        when(eventService.ingestEvent(eventType, payload)).thenReturn(response);

        ReflectionTestUtils.setField(response, "id", eventId);
        mockMvc.perform(post(EVENTS_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.eventType").value(eventType))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.payload.orderId").value(123));

        verify(eventService).ingestEvent(eventType, payload);
    }

    private static String requestBody(String eventType, String payload) {
        return "{\"eventType\":\"" + eventType + "\",\"payload\":" + payload + "}";
    }

    private static JsonNode json(String value) {
        return OBJECT_MAPPER.readTree(value);
    }
}
