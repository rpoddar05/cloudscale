package com.rpodd.cloudscale.repository;

import com.rpodd.cloudscale.entity.Event;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {

    @Modifying
    @Query(value= """
            INSERT INTO events (
                    id,
                    event_type,
                    payload,
                    created_at,
                    idempotency_key)
            VALUES (
                :id,
                :eventType,
                CAST(:payload AS jsonb), --	Converts the supplied JSON string into PostgreSQL JSONB.
                :createdAt,
                :idempotencyKey)
            ON CONFLICT (idempotency_key) DO NOTHING --Atomically handles duplicate idempotency keys.
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("eventType") String eventType,
            @Param("payload") String payload,
            @Param("createdAt") OffsetDateTime createdAt,
            @Param("idempotencyKey") String idempotencyKey
    );

    Optional<Event> findByIdempotencyKey(String idempotencyKey);

    @Query(value = """
        SELECT EXISTS (
            SELECT 1
            FROM events
            WHERE idempotency_key = :idempotencyKey
              AND payload = CAST(:payload AS jsonb)
        )
        """, nativeQuery = true)
    boolean hasMatchingPayload(
            @Param("idempotencyKey") String idempotencyKey,
            @Param("payload") String payload
    );
}
