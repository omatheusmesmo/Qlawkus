package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;

/**
 * One recorded owner note and its delivery status ({@code queued}, {@code delivered}, {@code undelivered}).
 *
 * @param id        note identifier
 * @param worker    target worker name
 * @param text      plain-text note body
 * @param status    delivery status word
 * @param tone      pill tone ({@code ok}, {@code err}, or empty)
 * @param created   when the note was recorded
 * @param delivered when the note was delivered, or null when queued or undelivered
 */
public record NoteView(String id, String worker, String text, String status, String tone, TimeLabel created,
        TimeLabel delivered) {
}
