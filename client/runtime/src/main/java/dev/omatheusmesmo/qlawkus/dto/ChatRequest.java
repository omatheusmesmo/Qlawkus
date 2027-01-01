package dev.omatheusmesmo.qlawkus.dto;

import jakarta.validation.constraints.NotBlank;

import dev.omatheusmesmo.qlawkus.agent.ToolProgress;

/**
 * A chat message. {@code toolProgress} is optional: it picks how much tool activity the streamed
 * reply carries ({@code off}, {@code status}, {@code preview} or {@code verbose}), and defaults to
 * {@code preview}. {@code tier} is optional: {@code primary}, {@code secondary} or {@code fallback}
 * pins that model for this turn when the owner permits it.
 */
public record ChatRequest(
        @NotBlank String message,
        ToolProgress toolProgress,
        String sessionId,
        String tier) {

    public ChatRequest(String message) {
        this(message, null, null, null);
    }

    public ChatRequest(String message, ToolProgress toolProgress, String sessionId) {
        this(message, toolProgress, sessionId, null);
    }

    public ToolProgress effectiveToolProgress() {
        return toolProgress == null ? ToolProgress.DEFAULT : toolProgress;
    }

    /** Whether the caller named a session explicitly. */
    public boolean namedSession() {
        return sessionId != null && !sessionId.isBlank();
    }
}
