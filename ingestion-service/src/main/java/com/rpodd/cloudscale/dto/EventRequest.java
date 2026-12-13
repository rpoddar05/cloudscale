package com.rpodd.cloudscale.dto;

import com.rpodd.cloudscale.validation.ValidPayload;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

public record EventRequest(

        @NotBlank(message = "Event type is required") @Size(max = 100, message = "Event type cannot exceed 100 characters") String eventType,

        @NotNull(message = "Payload is required") @ValidPayload JsonNode payload

) {
}