package com.rpodd.cloudscale.service;

import com.rpodd.cloudscale.entity.Event;
import com.rpodd.cloudscale.exception.EventNotFoundException;
import com.rpodd.cloudscale.exception.IdempotencyConflictException;
import com.rpodd.cloudscale.repository.EventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
public class EventService {

    private final EventRepository eventRepository;

    public EventService(EventRepository eventRepository) {
        this.eventRepository = eventRepository;
    }

    @Transactional
    public EventIngestionResult ingestEvent(String eventType, JsonNode payload, String idempotencyKey) {

        int insertedRows = eventRepository.insertIfAbsent(
                UUID.randomUUID(),
                eventType,
                payload.toString(),
                OffsetDateTime.now(),
                idempotencyKey
        );

        Event event = eventRepository
                .findByIdempotencyKey(idempotencyKey)
                .orElseThrow(() -> new IllegalStateException(
                        "Event not found after insertion attempt"
                ));

        if(insertedRows == 1){
            //new event created
            return new EventIngestionResult(event, true);
        }

        boolean sameEventType = event.getEventType().equals(eventType);
        boolean samePayload = event.getPayload().equals(payload);

        if (!sameEventType || !samePayload) {
            throw new IdempotencyConflictException(idempotencyKey);
        }


        return new EventIngestionResult(event, false);
    }

    @Transactional(readOnly = true)
    public Event getEventById(UUID eventId) {
        return eventRepository.findById(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
    }
}