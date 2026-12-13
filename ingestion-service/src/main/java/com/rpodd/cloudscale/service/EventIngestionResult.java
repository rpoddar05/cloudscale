package com.rpodd.cloudscale.service;

import com.rpodd.cloudscale.entity.Event;

public record EventIngestionResult(
        Event event,
        boolean created
) {
}
