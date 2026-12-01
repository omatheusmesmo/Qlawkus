package dev.omatheusmesmo.qlawkus.approval;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * The owner prompt for a request that is waiting for a decision, as its approval card. A channel that can show
 * buttons draws the card's actions; one that cannot sends the card as text, which names the commands
 * {@code /approve <id>} and {@code /deny <id>}. Both routes end at the same {@link ApprovalService}, behind the
 * same allowlist.
 */
public record ApprovalPromptEvent(String providerId, String chatId, String requestId, MessageCard card) {
}
