package dev.omatheusmesmo.qlawkus.dto;

import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import jakarta.validation.constraints.NotBlank;

/**
 * A chat message. {@code toolProgress} is optional: it picks how much tool activity the streamed
 * reply carries ({@code off}, {@code status}, {@code preview} or {@code verbose}), and defaults to
 * {@code preview}.
 */
public record ChatRequest(
  @NotBlank String message,
  ToolProgress toolProgress,
  String sessionId
) {

  public ChatRequest(String message) {
    this(message, null, null);
  }

  public ToolProgress effectiveToolProgress() {
    return toolProgress == null ? ToolProgress.DEFAULT : toolProgress;
  }

  /** Whether the caller named a session explicitly. */
  public boolean namedSession() {
    return sessionId != null && !sessionId.isBlank();
  }
}
