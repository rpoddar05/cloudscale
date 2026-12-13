package com.rpodd.cloudscale.dto;

import com.rpodd.cloudscale.entity.Event;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.UUID;

public record EventResponse(
        UUID id,
        String eventType,
        JsonNode payload,
        String status,
        OffsetDateTime createdAt,
        OffsetDateTime processedAt
) {

    public static EventResponse from(Event event) {
        return new EventResponse(
                event.getId(),
                event.getEventType(),
                event.getPayload(),
                event.getStatus(),
                event.getCreatedAt(),
                event.getProcessedAt()
        );
    }
}
