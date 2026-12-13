package dev.omatheusmesmo.qlawkus.agent.ledger;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.memory.ChatMemory;
import io.quarkiverse.langchain4j.memory.HistoryViewChatMemory;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Shows the conversation's task ledger to the model on every round of a turn. The AI service computes the
 * {@link #view(List) view} of its buffer before each request of the tool loop, and the streamed loop reads
 * {@link #messages()} before each request, so both get the ledger as the last tool event left it, appended after the
 * persona in the system message. The system message the AI service builds is fixed for the turn, and its request
 * transformer applies to the first request only, so the view is the one seam that runs every round.
 *
 * <p>The ledger lives only in what is sent: the stored history never holds it. Anything written back (through
 * {@link #add}, {@link #set} or {@link #setHistory}) has the block removed first, so a view written back cannot
 * stack a second block. The delegate keeps its own behavior: a compacting memory computes its view first and the
 * ledger is appended to the result, so compaction never summarizes the ledger away.
 */
public final class LedgerChatMemory implements HistoryViewChatMemory {

    private static final String SEPARATOR = "\n\n";

    private final ChatMemory delegate;
    private final TaskLedgers ledgers;

    public LedgerChatMemory(ChatMemory delegate, TaskLedgers ledgers) {
        this.delegate = delegate;
        this.ledgers = ledgers;
    }

    /**
     * The memory this one shows the ledger on top of.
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
        withoutLedger(message).ifPresent(delegate::add);
    }

    @Override
    public List<ChatMessage> messages() {
        return withLedger(delegate.messages(), history());
    }

    @Override
    public void set(Iterable<ChatMessage> messages) {
        List<ChatMessage> list = new ArrayList<>();
        messages.forEach(list::add);
        delegate.set(withoutLedger(list));
    }

    @Override
    public void clear() {
        ledgers.clear(delegate.id());
        delegate.clear();
    }

    @Override
    public List<ChatMessage> history() {
        return delegate instanceof HistoryViewChatMemory view ? view.history() : new ArrayList<>(delegate.messages());
    }

    @Override
    public List<ChatMessage> view(List<ChatMessage> history) {
        List<ChatMessage> clean = withoutLedger(history);
        List<ChatMessage> view = delegate instanceof HistoryViewChatMemory compacting ? compacting.view(clean) : clean;
        return withLedger(view, clean);
    }

    @Override
    public void setHistory(List<ChatMessage> history) {
        List<ChatMessage> clean = withoutLedger(history);
        if (delegate instanceof HistoryViewChatMemory view) {
            view.setHistory(clean);
        } else {
            delegate.set(clean);
        }
    }

    private List<ChatMessage> withLedger(List<ChatMessage> view, List<ChatMessage> history) {
        Optional<String> block = ledgers.render(delegate.id(), history);
        if (block.isEmpty()) {
            return new ArrayList<>(view);
        }
        List<ChatMessage> messages = new ArrayList<>(view.size() + 1);
        boolean placed = false;
        for (ChatMessage message : view) {
            if (!placed && message instanceof SystemMessage system) {
                messages.add(SystemMessage.from(system.text() + SEPARATOR + block.get()));
                placed = true;
            } else {
                messages.add(message);
            }
        }
        if (!placed) {
            messages.addFirst(SystemMessage.from(block.get()));
        }
        return messages;
    }

    private static List<ChatMessage> withoutLedger(List<ChatMessage> messages) {
        List<ChatMessage> clean = new ArrayList<>(messages.size());
        for (ChatMessage message : messages) {
            withoutLedger(message).ifPresent(clean::add);
        }
        return clean;
    }

    private static Optional<ChatMessage> withoutLedger(ChatMessage message) {
        if (!(message instanceof SystemMessage system)) {
            return Optional.of(message);
        }
        String text = system.text();
        int open = text.indexOf(TaskLedger.OPEN);
        if (open < 0) {
            return Optional.of(message);
        }
        int close = text.indexOf(TaskLedger.CLOSE, open);
        String after = close < 0 ? "" : text.substring(close + TaskLedger.CLOSE.length());
        String before = text.substring(0, open);
        if (before.endsWith(SEPARATOR)) {
            before = before.substring(0, before.length() - SEPARATOR.length());
        }
        String kept = before + after;
        return kept.isBlank() ? Optional.empty() : Optional.of(SystemMessage.from(kept));
    }
}
