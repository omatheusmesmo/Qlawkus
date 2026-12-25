package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;

import dev.omatheusmesmo.qlawkus.tool.quarantine.ToolQuarantine;

/** A tool the agent is not offered right now and when it comes back on probation. */
public record QuarantinedToolView(String tool, Instant since, Instant until) {

    public static QuarantinedToolView of(ToolQuarantine.Entry entry) {
        return new QuarantinedToolView(entry.tool(), entry.since(), entry.until());
    }
}
