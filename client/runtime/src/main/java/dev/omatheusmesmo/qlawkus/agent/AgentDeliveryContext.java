package dev.omatheusmesmo.qlawkus.agent;

import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class AgentDeliveryContext {

    private static final ThreadLocal<Holder> HOLDER = ThreadLocal.withInitial(Holder::new);

    public void set(String memoryId, String providerId, String chatId) {
        restore(new Snapshot(memoryId, providerId, chatId));
    }

    public void set(String memoryId, String providerId, String chatId, boolean unattended) {
        restore(new Snapshot(memoryId, providerId, chatId, null, unattended));
    }

    /** As {@link #set(String, String, String, boolean)}, for a turn that answers in {@code threadId} of the chat. */
    public void set(String memoryId, String providerId, String chatId, String threadId, boolean unattended) {
        restore(new Snapshot(memoryId, providerId, chatId, null, unattended, threadId));
    }

    public void setUnattended(boolean unattended) {
        HOLDER.get().unattended = unattended;
    }

    public Scope scoped(String memoryId, String providerId, String chatId, boolean unattended) {
        Snapshot previous = snapshot();
        boolean hadHolder = previous.memoryId() != null || previous.providerId() != null
                || previous.chatId() != null || previous.threadId() != null || previous.authenticatedOwner() != null
                || previous.unattended();
        set(memoryId, providerId, chatId, unattended);
        return () -> {
            if (hadHolder) {
                restore(previous);
            } else {
                clear();
            }
        };
    }

    public String memoryId() {
        return HOLDER.get().memoryId;
    }

    public String providerId() {
        return HOLDER.get().providerId;
    }

    public String chatId() {
        return HOLDER.get().chatId;
    }

    /** The thread of the chat the turn answers in, or {@code null} when it answers in the chat itself. */
    public String threadId() {
        return HOLDER.get().threadId;
    }

    public boolean unattended() {
        return HOLDER.get().unattended;
    }

    public boolean hasDeliveryInfo() {
        Holder h = HOLDER.get();
        return h.providerId != null && h.chatId != null;
    }

    public void clear() {
        HOLDER.remove();
    }

    public Snapshot snapshot() {
        Holder h = HOLDER.get();
        return new Snapshot(h.memoryId, h.providerId, h.chatId, h.authenticatedOwner, h.unattended, h.threadId);
    }

    public void restore(Snapshot snapshot) {
        Holder h = HOLDER.get();
        h.memoryId = snapshot.memoryId();
        h.providerId = snapshot.providerId();
        h.chatId = snapshot.chatId();
        h.authenticatedOwner = snapshot.authenticatedOwner();
        h.unattended = snapshot.unattended();
        h.threadId = snapshot.threadId();
    }

    public interface Scope extends AutoCloseable {

        @Override
        void close();
    }

    public record Snapshot(String memoryId, String providerId, String chatId, String authenticatedOwner,
            boolean unattended, String threadId) {

        public Snapshot(String memoryId, String providerId, String chatId, String authenticatedOwner,
                boolean unattended) {
            this(memoryId, providerId, chatId, authenticatedOwner, unattended, null);
        }

        public Snapshot(String memoryId, String providerId, String chatId) {
            this(memoryId, providerId, chatId, null, false);
        }

        public Snapshot(String memoryId, String providerId, String chatId, String authenticatedOwner) {
            this(memoryId, providerId, chatId, authenticatedOwner, false);
        }
    }

    private static class Holder {
        String memoryId;
        String providerId;
        String chatId;
        String threadId;
        String authenticatedOwner;
        boolean unattended;
    }
}
