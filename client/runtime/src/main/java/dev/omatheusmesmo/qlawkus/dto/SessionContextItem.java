package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;

/** The /context report for one session. */
public record SessionContextItem(
        String id,
        String title,
        SessionKind kind,
        SessionStatus status,
        Lifetime lifetime,
        int tokensUsed,
        int windowLimit,
        int contextPercent,
        int compactionCount,
        Instant lastCompactionAt,
        String idle) {
}
