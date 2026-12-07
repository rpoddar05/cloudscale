package com.rpodd.cloudscale.controller;

import com.rpodd.cloudscale.dto.EventRequest;
import com.rpodd.cloudscale.dto.EventResponse;
import com.rpodd.cloudscale.entity.Event;
import com.rpodd.cloudscale.service.EventIngestionResult;
import com.rpodd.cloudscale.service.EventService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @PostMapping
    public ResponseEntity<EventResponse> createEvent(
            @RequestHeader("Idempotency-Key")
            @NotBlank(message = "Idempotency-Key is required")
            @Size(max = 255, message = "Idempotency key cannot exceed 255 characters")
            String idempotencyKey,
            @Valid @RequestBody EventRequest request) {

        EventIngestionResult result = eventService.ingestEvent(
                request.eventType(),
                request.payload(),
                idempotencyKey);

        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;

        return ResponseEntity
                .status(status)
                .body(EventResponse.from(result.event()));
    }

    @GetMapping("/{eventId}")
    public ResponseEntity<EventResponse> getEventById(@PathVariable("eventId") UUID eventId) {
        Event event = eventService.getEventById(eventId);
        return ResponseEntity.ok(EventResponse.from(event));
    }
}
