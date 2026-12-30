package dev.omatheusmesmo.qlawkus.agent.ledger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import io.quarkiverse.langchain4j.memory.HistoryViewChatMemory;
import io.quarkus.logging.Log;

/**
 * Shows the model what changes on every round (the time and the conversation's task ledger) inside the last message of
 * the request. A provider's prompt cache reuses only an identical prefix, so in the system message these would make
 * every round pay for the whole history again.
 *
 * <p>
 * The block goes ahead of the owner's words, so the last thing the model reads is the request in the owner's
 * language, and after a tool result, so a long result is part of the prefix the next round reuses.
 *
 * <p>
 * The AI service computes the {@link #view(List) view} of its buffer before each request of the tool loop, and the
 * streamed loop reads {@link #messages()} before each request, so both get the ledger as the last tool event left it.
 * The system message is fixed for the turn, and the AI service's request transformer applies to the first request only,
 * so the view is the one seam that runs every round.
 *
 * <p>
 * The block lives only in what is sent. The message that carries it says so in an attribute, which is not sent to
 * the model, and anything written back (through {@link #add}, {@link #set} or {@link #setHistory}) has it removed
 * first. A message that merely quotes such a block has no attribute and is kept as it is. The delegate keeps its own
 * behavior: a compacting memory computes its view first, so compaction never summarizes the block.
 */
public final class TurnContextChatMemory implements HistoryViewChatMemory {

    public static final String OPEN = "<turn-context>";
    private static final String CLOSE = "</turn-context>";
    private static final String SEPARATOR = "\n\n";
    private static final String ATTRIBUTE = "qlawkus.turn-context";

    private final ChatMemory delegate;
    private final TaskLedgers ledgers;
    private final Supplier<String> now;

    public TurnContextChatMemory(ChatMemory delegate, TaskLedgers ledgers, Supplier<String> now) {
        this.delegate = delegate;
        this.ledgers = ledgers;
        this.now = now;
    }

    /**
     * The memory this one shows the turn's context on top of.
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
        delegate.add(withoutContext(message));
    }

    @Override
    public List<ChatMessage> messages() {
        return withContext(delegate.messages(), history());
    }

    @Override
    public void set(Iterable<ChatMessage> messages) {
        List<ChatMessage> list = new ArrayList<>();
        messages.forEach(list::add);
        delegate.set(withoutContext(list));
    }

    /**
     * Forgets the conversation of a crew worker and keeps any other. The AI service calls this for each conversation it
     * served when it is destroyed, which is when the application stops, and the delegate would delete them from the
     * store. What the owner wants forgotten goes through {@code ConversationLifecycle}.
     */
    @Override
    public void clear() {
        if (!ConversationId.isCrew(String.valueOf(delegate.id()))) {
            Log.debugf("Conversation %s stays stored when its memory is cleared", delegate.id());
            return;
        }
        ledgers.reset(delegate.id());
        delegate.clear();
    }

    @Override
    public List<ChatMessage> history() {
        return delegate instanceof HistoryViewChatMemory view ? view.history() : new ArrayList<>(delegate.messages());
    }

    @Override
    public List<ChatMessage> view(List<ChatMessage> history) {
        List<ChatMessage> clean = withoutContext(history);
        List<ChatMessage> view = delegate instanceof HistoryViewChatMemory compacting ? compacting.view(clean) : clean;
        return withContext(view, clean);
    }

    @Override
    public void setHistory(List<ChatMessage> history) {
        List<ChatMessage> clean = withoutContext(history);
        if (delegate instanceof HistoryViewChatMemory view) {
            view.setHistory(clean);
        } else {
            delegate.set(clean);
        }
    }

    private List<ChatMessage> withContext(List<ChatMessage> view, List<ChatMessage> history) {
        List<ChatMessage> messages = new ArrayList<>(view);
        if (messages.isEmpty()) {
            return messages;
        }
        String block = OPEN + "\n" + now.get()
                + ledgers.render(delegate.id(), history).map(ledger -> "\n" + ledger).orElse("") + "\n" + CLOSE;
        ChatMessage last = messages.getLast();
        if (last instanceof UserMessage user) {
            messages.set(messages.size() - 1, user.toBuilder()
                    .contents(prepend(user.contents(), block))
                    .attributes(marked(user.attributes(), block))
                    .build());
        } else if (last instanceof ToolExecutionResultMessage result) {
            messages.set(messages.size() - 1, result.toBuilder()
                    .contents(append(result.contents(), block))
                    .attributes(marked(result.attributes(), block))
                    .build());
        }
        return messages;
    }

    private static List<Content> prepend(List<Content> contents, String block) {
        List<Content> parts = new ArrayList<>(contents);
        if (parts.getFirst() instanceof TextContent text) {
            parts.set(0, TextContent.from(block + SEPARATOR + text.text()));
        } else {
            parts.addFirst(TextContent.from(block));
        }
        return parts;
    }

    private static List<Content> append(List<Content> contents, String block) {
        List<Content> parts = new ArrayList<>(contents);
        if (!parts.isEmpty() && parts.getLast() instanceof TextContent text) {
            parts.set(parts.size() - 1, TextContent.from(text.text() + SEPARATOR + block));
        } else {
            parts.add(TextContent.from(block));
        }
        return parts;
    }

    /** {@code messages} as they are kept, for code that reads what a model request carries. */
    public static List<ChatMessage> withoutContext(List<ChatMessage> messages) {
        return messages.stream().map(TurnContextChatMemory::withoutContext).toList();
    }

    private static ChatMessage withoutContext(ChatMessage message) {
        if (message instanceof UserMessage user && user.attributes().get(ATTRIBUTE) instanceof String block) {
            List<Content> parts = new ArrayList<>(user.contents());
            String text = ((TextContent) parts.removeFirst()).text();
            if (text.length() > block.length()) {
                parts.addFirst(TextContent.from(text.substring(block.length() + SEPARATOR.length())));
            }
            return user.toBuilder().contents(parts).attributes(unmarked(user.attributes())).build();
        }
        if (message instanceof ToolExecutionResultMessage result
                && result.attributes().get(ATTRIBUTE) instanceof String block) {
            List<Content> parts = new ArrayList<>(result.contents());
            String text = ((TextContent) parts.removeLast()).text();
            if (text.length() > block.length()) {
                parts.add(TextContent.from(
                        text.substring(0, text.length() - block.length() - SEPARATOR.length())));
            }
            return result.toBuilder().contents(parts).attributes(unmarked(result.attributes())).build();
        }
        return message;
    }

    private static Map<String, Object> marked(Map<String, Object> attributes, String block) {
        Map<String, Object> marked = new HashMap<>(attributes);
        marked.put(ATTRIBUTE, block);
        return marked;
    }

    private static Map<String, Object> unmarked(Map<String, Object> attributes) {
        Map<String, Object> unmarked = new HashMap<>(attributes);
        unmarked.remove(ATTRIBUTE);
        return unmarked;
    }
}
