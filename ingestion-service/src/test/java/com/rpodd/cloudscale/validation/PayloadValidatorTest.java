package com.rpodd.cloudscale.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PayloadValidatorTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final PayloadValidator validator = new PayloadValidator();

    @Test
    void acceptsJavaNullBecauseNotNullHandlesPresenceSeparately() {
        assertTrue(validator.isValid(null, null));
    }

    @ParameterizedTest(name = "rejects {0}")
    @MethodSource("invalidJsonPayloads")
    void rejectsPayloadsThatAreNotNonEmptyObjects(String description, JsonNode payload) {
        assertFalse(validator.isValid(payload, null));
    }

    static Stream<Arguments> invalidJsonPayloads() {
        return Stream.of(
                Arguments.of("JSON null", json("null")),
                Arguments.of("an empty object", json("{}")),
                Arguments.of("an empty array", json("[]")),
                Arguments.of("a non-empty array", json("[1]")),
                Arguments.of("a string", json("\"text\"")),
                Arguments.of("a numeric value", json("42")),
                Arguments.of("a boolean", json("true"))
        );
    }

    @Test
    void acceptsValidNonEmptyObject() {
        assertTrue(validator.isValid(json("{\"key\":\"value\"}"), null));
    }

    private static JsonNode json(String value) {
        return OBJECT_MAPPER.readTree(value);
    }
}