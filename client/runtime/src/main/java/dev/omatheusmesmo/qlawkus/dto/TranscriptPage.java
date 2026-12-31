package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/** Messages that match, newest first. {@code nextCursor} asks for the ones after them, and is {@code null} at the end. */
public record TranscriptPage(List<TranscriptHit> hits, String nextCursor) {
}
