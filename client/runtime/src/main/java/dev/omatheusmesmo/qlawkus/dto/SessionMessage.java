package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/**
 * One thing said in a session: {@code role} is {@code user} or {@code assistant}. {@code recalledFactIds} are the facts
 * active memory gave the model for this reply, empty for what the owner said.
 */
public record SessionMessage(String role, String text, List<String> recalledFactIds) {

    public SessionMessage(String role, String text) {
        this(role, text, List.of());
    }
}
