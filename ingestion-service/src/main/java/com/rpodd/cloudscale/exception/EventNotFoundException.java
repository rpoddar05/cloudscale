package com.rpodd.cloudscale.exception;

import java.util.UUID;

public class EventNotFoundException  extends RuntimeException{

    public EventNotFoundException(UUID eventId) {
        super("Event not found with ID: " + eventId);
    }
}
