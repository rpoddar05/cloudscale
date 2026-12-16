package com.rpodd.cloudscale.service;

import com.rpodd.cloudscale.entity.Event;
import com.rpodd.cloudscale.entity.OutboxEvent;
import com.rpodd.cloudscale.exception.EventNotFoundException;
import com.rpodd.cloudscale.exception.IdempotencyConflictException;
import com.rpodd.cloudscale.repository.EventRepository;
import com.rpodd.cloudscale.repository.OutboxEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
public class EventService {

    private final EventRepository eventRepository;
    private final OutboxEventRepository outboxEventRepository;

    public EventService(EventRepository eventRepository, OutboxEventRepository outboxEventRepository) {
        this.eventRepository = eventRepository;
        this.outboxEventRepository = outboxEventRepository;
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

            OutboxEvent outboxEvent = new OutboxEvent(
                    event.getId(),
                    event.getEventType(),
                    event.getPayload()
            );

            outboxEventRepository.save(outboxEvent);

            //new event created
            return new EventIngestionResult(event, true);
        }

        if (!event.getEventType().equals(eventType)
                || !eventRepository.hasMatchingPayload(idempotencyKey, payload.toString())) {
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