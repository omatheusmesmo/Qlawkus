package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;

@Entity
@Table(name = "activity_log")
public class ActivityLogEntity extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "occurred_at", nullable = false)
    public Instant occurredAt;

    @Column(nullable = false, length = 32)
    public String kind;

    @Column(nullable = false, length = 255)
    public String name;

    @Column(nullable = false, length = 64)
    public String outcome;

    @Column(name = "duration_ms", nullable = false)
    public long durationMs;

    @Column(length = 255)
    public String destination;

    @Column(name = "conversation_id", length = 255)
    public String conversationId;

    void copyFrom(ActivityEntry entry) {
        occurredAt = entry.when();
        kind = entry.kind().name();
        name = entry.name();
        outcome = entry.outcome();
        durationMs = entry.durationMs();
        destination = entry.destination();
        conversationId = entry.conversationId();
    }

    ActivityEntry toEntry() {
        return new ActivityEntry(occurredAt, ActivityKind.valueOf(kind), name, outcome, durationMs,
                destination, conversationId);
    }
}
