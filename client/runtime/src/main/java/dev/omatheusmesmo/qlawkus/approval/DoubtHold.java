package dev.omatheusmesmo.qlawkus.approval;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.agent.AgentTurn;

/**
 * Remembers, in memory and per conversation, the next tool call the model asked to hold for the owner's approval.
 * A flag is consumed by the first matching call or cleared when the turn that raised it closes. Reasons are model
 * text and are never logged.
 */
@ApplicationScoped
public class DoubtHold {

    private record Flag(AgentTurn turn, String reason) {
    }

    private final ConcurrentMap<String, ConcurrentMap<String, Flag>> byConversation = new ConcurrentHashMap<>();

    public void flag(String conversation, String tool, String reason) {
        if (conversation == null || conversation.isBlank() || tool == null || tool.isBlank()) {
            return;
        }
        String normalized = tool.strip();
        String text = reason == null ? "" : reason.strip();
        AgentTurn turn = AgentTurn.forConversation(conversation).orElse(null);
        Flag flag = new Flag(turn, text);
        byConversation.compute(conversation, (ignored, existing) -> {
            ConcurrentMap<String, Flag> flags = existing != null ? existing : new ConcurrentHashMap<>();
            flags.put(normalized, flag);
            return flags;
        });
        if (turn != null && !turn.afterClose(() -> clearTurn(conversation, turn))) {
            clearTurn(conversation, turn);
        }
    }

    public boolean holds(String tool, String arguments, Object memoryId) {
        if (memoryId == null || tool == null) {
            return false;
        }
        String key = memoryId.toString();
        String[] reason = new String[1];
        byConversation.computeIfPresent(key, (ignored, flags) -> {
            Flag removed = flags.remove(tool);
            if (removed != null) {
                reason[0] = removed.reason();
            }
            return flags.isEmpty() ? null : flags;
        });
        if (reason[0] == null) {
            return false;
        }
        UnattendedHolds.recordDoubt(reason[0]);
        return true;
    }

    private void clearTurn(String conversation, AgentTurn turn) {
        byConversation.computeIfPresent(conversation, (ignored, flags) -> {
            flags.entrySet().removeIf(entry -> entry.getValue().turn() == turn);
            return flags.isEmpty() ? null : flags;
        });
    }
}
