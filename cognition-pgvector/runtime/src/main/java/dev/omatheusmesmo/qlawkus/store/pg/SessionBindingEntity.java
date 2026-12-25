package dev.omatheusmesmo.qlawkus.store.pg;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;

@Entity
@Table(name = "session_binding")
public class SessionBindingEntity extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "session_id", nullable = false)
    public SessionEntity session;

    @Column(nullable = false)
    public int ordinal;

    @Column(nullable = false)
    public String providerId;

    @Column(nullable = false)
    public String chatId;

    public String threadId;

    static SessionBindingEntity of(SessionEntity session, int ordinal, SessionBinding binding) {
        SessionBindingEntity entity = new SessionBindingEntity();
        entity.session = session;
        entity.ordinal = ordinal;
        entity.providerId = binding.providerId();
        entity.chatId = binding.chatId();
        entity.threadId = binding.threadId();
        return entity;
    }

    SessionBinding toBinding() {
        return new SessionBinding(providerId, chatId, threadId);
    }
}
