package dev.omatheusmesmo.qlawkus.approval;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * The owner prompt for a request that is waiting for a decision, as its approval card. A channel that can show
 * buttons draws the card's actions; one that cannot sends the card as text, which names the commands
 * {@code /approve <id>} and {@code /deny <id>}. Both routes end at the same {@link ApprovalService}, behind the
 * same allowlist. {@code crewId} names the crew whose worker asked, so a channel that gives a crew a place of its
 * own (a Discord thread) can show the prompt there. {@code threadId} is the thread of {@code chatId} the
 * request was raised in, or {@code null}; the prompt goes there so the owner sees it where they asked.
 * {@code language} is the language the card was written in, or {@code null}, so the card that replaces it once the
 * request is decided is written in the same one.
 */
public record ApprovalPromptEvent(String providerId, String chatId, String requestId, MessageCard card,
        Optional<String> crewId, String threadId, String language) {

    public ApprovalPromptEvent(String providerId, String chatId, String requestId, MessageCard card,
            Optional<String> crewId, String threadId) {
        this(providerId, chatId, requestId, card, crewId, threadId, null);
    }

    public ApprovalPromptEvent(String providerId, String chatId, String requestId, MessageCard card,
            Optional<String> crewId) {
        this(providerId, chatId, requestId, card, crewId, null);
    }

    public ApprovalPromptEvent(String providerId, String chatId, String requestId, MessageCard card) {
        this(providerId, chatId, requestId, card, Optional.empty(), null);
    }
}
