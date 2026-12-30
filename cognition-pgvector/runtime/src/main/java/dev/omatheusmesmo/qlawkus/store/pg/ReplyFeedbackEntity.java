package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import dev.omatheusmesmo.qlawkus.feedback.Rating;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;

@Entity
@Table(name = "reply_feedback")
public class ReplyFeedbackEntity extends PanacheEntityBase {

    @Id
    @Column(name = "turn_id", length = 36)
    public String turnId;

    @Column(name = "conversation_id", nullable = false)
    public String conversationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    public Rating rating;

    @Column(nullable = false, columnDefinition = "TEXT")
    public String body;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;
}
