package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;

@Entity
@Table(name = "session_task_state")
public class DurableTaskStateEntity extends PanacheEntityBase {

    @Id
    @Column(name = "session_id", length = 160)
    public String sessionId;

    @Column(nullable = false, columnDefinition = "TEXT")
    public String body;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;
}
