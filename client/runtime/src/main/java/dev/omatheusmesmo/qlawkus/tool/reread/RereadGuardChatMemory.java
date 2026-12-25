package dev.omatheusmesmo.qlawkus.tool.reread;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.memory.ChatMemory;
import io.quarkiverse.langchain4j.memory.HistoryViewChatMemory;

/**
 * Shows the {@link RereadGuard} what the model is about to see. The synchronous tool loop builds each request from
 * {@link #view(List)} and the streamed one from {@link #messages()}, so both pass here on every round, after the
 * delegate compacted or evicted what it had to.
 */
public final class RereadGuardChatMemory implements HistoryViewChatMemory {

    private final ChatMemory delegate;
    private final RereadGuard guard;
    private final BiConsumer<Object, List<ChatMessage>> observer;

    public RereadGuardChatMemory(ChatMemory delegate, RereadGuard guard) {
        this(delegate, guard, (id, context) -> {
        });
    }

    /**
     * The observer is given the conversation id and the messages of every request, as the model gets them.
     */
    public RereadGuardChatMemory(ChatMemory delegate, RereadGuard guard,
            BiConsumer<Object, List<ChatMessage>> observer) {
        this.delegate = delegate;
        this.guard = guard;
        this.observer = observer;
    }

    /**
     * The memory whose context this one reports.
     */
    public ChatMemory delegate() {
        return delegate;
    }

    @Override
    public Object id() {
        return delegate.id();
    }

    @Override
    public void add(ChatMessage message) {
        delegate.add(message);
    }

    @Override
    public List<ChatMessage> messages() {
        return outgoing(delegate.messages());
    }

    @Override
    public void set(Iterable<ChatMessage> messages) {
        delegate.set(messages);
    }

    @Override
    public void clear() {
        guard.forget(delegate.id());
        delegate.clear();
    }

    @Override
    public List<ChatMessage> history() {
        return delegate instanceof HistoryViewChatMemory view ? view.history() : new ArrayList<>(delegate.messages());
    }

    @Override
    public List<ChatMessage> view(List<ChatMessage> history) {
        return outgoing(delegate instanceof HistoryViewChatMemory compacting ? compacting.view(history) : history);
    }

    private List<ChatMessage> outgoing(List<ChatMessage> context) {
        List<ChatMessage> messages = guard.outgoing(delegate.id(), context);
        observer.accept(delegate.id(), messages);
        return messages;
    }

    @Override
    public void setHistory(List<ChatMessage> history) {
        if (delegate instanceof HistoryViewChatMemory view) {
            view.setHistory(history);
        } else {
            delegate.set(history);
        }
    }
}
