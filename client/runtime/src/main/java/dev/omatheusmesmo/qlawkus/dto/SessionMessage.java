package dev.omatheusmesmo.qlawkus.dto;

/** One thing said in a session: {@code role} is {@code user} or {@code assistant}. */
public record SessionMessage(String role, String text) {
}
