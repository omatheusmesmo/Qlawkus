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

    public void setUnattended(boolean unattended) {
        HOLDER.get().unattended = unattended;
    }

    public Scope scoped(String memoryId, String providerId, String chatId, boolean unattended) {
        Snapshot previous = snapshot();
        boolean hadHolder = previous.memoryId() != null || previous.providerId() != null
                || previous.chatId() != null || previous.authenticatedOwner() != null || previous.unattended();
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
        return new Snapshot(h.memoryId, h.providerId, h.chatId, h.authenticatedOwner, h.unattended);
    }

    public void restore(Snapshot snapshot) {
        Holder h = HOLDER.get();
        h.memoryId = snapshot.memoryId();
        h.providerId = snapshot.providerId();
        h.chatId = snapshot.chatId();
        h.authenticatedOwner = snapshot.authenticatedOwner();
        h.unattended = snapshot.unattended();
    }

    public interface Scope extends AutoCloseable {

        @Override
        void close();
    }

    public record Snapshot(String memoryId, String providerId, String chatId, String authenticatedOwner,
            boolean unattended) {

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
        String authenticatedOwner;
        boolean unattended;
    }
}
