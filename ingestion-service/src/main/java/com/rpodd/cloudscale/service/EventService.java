package com.rpodd.cloudscale.service;

import com.rpodd.cloudscale.entity.Event;
import com.rpodd.cloudscale.exception.EventNotFoundException;
import com.rpodd.cloudscale.repository.EventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

@Service
public class EventService {

    private final EventRepository eventRepository;

    public EventService(EventRepository eventRepository) {
        this.eventRepository = eventRepository;
    }

    @Transactional
    public Event ingestEvent(String eventType, JsonNode payload) {

        Event event = new Event(eventType, payload);

        return eventRepository.save(event);
    }

    @Transactional(readOnly = true)
    public Event getEventById(UUID eventId) {
        return eventRepository.findById(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
    }
}