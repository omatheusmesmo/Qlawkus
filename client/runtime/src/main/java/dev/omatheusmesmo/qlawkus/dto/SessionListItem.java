package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;

/** One row in a session list for the REST API and the console. */
public record SessionListItem(
        String id,
        String title,
        SessionKind kind,
        SessionStatus status,
        Lifetime lifetime,
        String idle,
        List<String> bindings,
        int contextPercent) {
}
