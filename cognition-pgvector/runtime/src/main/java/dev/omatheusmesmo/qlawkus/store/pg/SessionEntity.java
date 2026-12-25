package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;

@Entity
@Table(name = "session")
public class SessionEntity extends PanacheEntityBase {

    @Id
    @Column(length = 160)
    public String id;

    @Column(nullable = false, length = 16)
    public String kind;

    @Column(nullable = false, length = 16)
    public String status;

    @Column(nullable = false, length = 16)
    public String lifetime;

    @Column(length = 40)
    public String ttl;

    @Column(columnDefinition = "TEXT")
    public String title;

    @Column(columnDefinition = "TEXT")
    public String summary;

    public Instant summaryAt;

    @Column(nullable = false)
    public Instant createdAt;

    @Column(nullable = false)
    public Instant lastActivityAt;

    @Column(nullable = false)
    public Instant updatedAt;

    public Instant closedAt;

    @Column(columnDefinition = "TEXT")
    public String closeReason;

    @OneToMany(mappedBy = "session", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("ordinal")
    public List<SessionBindingEntity> bindings = new ArrayList<>();

    void copyFrom(Session session) {
        kind = session.kind().name();
        status = session.status().name();
        lifetime = session.lifetime().name();
        ttl = session.ttl() == null ? null : session.ttl().toString();
        title = session.title();
        summary = session.summary();
        summaryAt = session.summaryAt();
        createdAt = session.createdAt();
        lastActivityAt = session.lastActivityAt();
        updatedAt = session.updatedAt();
        closedAt = session.closedAt();
        closeReason = session.closeReason();
        bindings.clear();
        int ordinal = 0;
        for (SessionBinding binding : session.bindings()) {
            bindings.add(SessionBindingEntity.of(this, ordinal++, binding));
        }
    }

    Session toSession() {
        return new Session(id, SessionKind.valueOf(kind), SessionStatus.valueOf(status), Lifetime.valueOf(lifetime),
                ttl == null ? null : Duration.parse(ttl), title, summary, summaryAt, createdAt, lastActivityAt, updatedAt,
                closedAt, closeReason, bindings.stream().map(SessionBindingEntity::toBinding).toList());
    }
}
