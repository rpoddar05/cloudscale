package com.rpodd.cloudscale.controller;

import com.rpodd.cloudscale.dto.EventRequest;
import com.rpodd.cloudscale.dto.EventResponse;
import com.rpodd.cloudscale.entity.Event;
import com.rpodd.cloudscale.service.EventService;
import jakarta.validation.Valid;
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
    public ResponseEntity<EventResponse> createEvent(@Valid @RequestBody EventRequest request) {

        Event event = eventService.ingestEvent(request.eventType(), request.payload());

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(EventResponse.from(event));
    }

    @GetMapping("/{eventId}")
    public ResponseEntity<EventResponse> getEventById(@PathVariable("eventId") UUID eventId) {
        Event event = eventService.getEventById(eventId);
        return ResponseEntity.ok(EventResponse.from(event));
    }
}
