package dev.omatheusmesmo.qlawkus.tool.reread;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.omatheusmesmo.qlawkus.config.FileConfig;
import dev.omatheusmesmo.qlawkus.model.ContextBudget;
import io.quarkiverse.langchain4j.compaction.CompactionMessages;

/**
 * Decides when a repeated file read may be answered with a pointer to the earlier result. The only evidence it accepts
 * is the context of the last request sent to the model: {@link RereadGuardChatMemory} hands it that context after
 * compaction and window eviction, and a read counts as visible only when its whole text is found there and hashes to
 * what the read returned. Tool result attributes, which are stored with the message and never sent to the model, say which
 * message to look at. A result that compaction pruned keeps them, so they never prove that the text is there.
 *
 * <p>
 * The context can also lose the text right after a pointer was given, when the next request compacts. So
 * {@link #withoutDanglingPointers} checks every pointer against the context it is sent in and, when the text is not there,
 * replaces the pointer by a note that asks for a new read. The stored history keeps the pointer. {@link ContextBudget}
 * runs the same check, because it cuts tool results to a model's window after the memory built the context.
 *
 * <p>
 * What a message becomes depends only on it and on the messages before it, so a context that only grows is sent
 * with the same start every time and a provider's prompt cache keeps working. An earlier message changes only when
 * compaction, eviction or a cut already changed one before it.
 *
 * <p>
 * Nothing survives a restart: until the first request of a conversation is built, no read is visible.
 */
@ApplicationScoped
public class RereadGuard {

    static final String READ_PATH = "qlawkus.read.path";
    static final String READ_HASH = "qlawkus.read.sha256";
    static final String READ_LENGTH = "qlawkus.read.length";
    static final String POINTER_HASH = "qlawkus.read.pointer.sha256";
    private static final String TEXT_HASHES = "qlawkus.read.text-hashes";

    private static final int MAX_CONVERSATIONS = 256;
    private static final int SHOWN_HASH_CHARS = 12;
    private static final String POINTER = "[The text is identical to the result of an earlier readFile of this path "
            + "(sha256 %s), which is still in this conversation. Use that result. "
            + "To get the text again, call readFile with force=true.]";
    private static final String GONE = "[The earlier readFile result this call pointed to (sha256 %s) is no longer shown in "
            + "full. For the text, call readFile with force=true, or with offset and limit for a part of it.]";

    private final boolean enabled;
    private final Map<String, Set<Read>> visible = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Set<Read>> eldest) {
            return size() > MAX_CONVERSATIONS;
        }
    });

    private record Read(String path, String hash) {
    }

    @Inject
    public RereadGuard(FileConfig config) {
        this(config.read().rereadGuard());
    }

    RereadGuard(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    /**
     * The short hash, as a pointer shows it, of the text {@code request} read in this invocation, whether the model got
     * the text or a pointer. Empty for a call the guard did not answer.
     */
    public static Optional<String> textHash(InvocationContext context, ToolExecutionRequest request) {
        InvocationParameters parameters = context.invocationParameters();
        Map<ToolExecutionRequest, String> hashes = parameters == null ? null : parameters.get(TEXT_HASHES);
        return Optional.ofNullable(hashes).map(known -> known.get(request)).map(RereadGuard::shown);
    }

    /**
     * Answers a call through {@link #answer(Object, String, boolean, ToolExecutionResult)} and leaves the hash of the
     * text in the invocation parameters, where the other components of the invocation can read it.
     */
    ToolExecutionResult answer(InvocationContext context, ToolExecutionRequest request, String path, boolean force,
            ToolExecutionResult result) {
        ToolExecutionResult answer = answer(context.chatMemoryId(), path, force, result);
        InvocationParameters parameters = context.invocationParameters();
        if (parameters != null) {
            parameters.asMap().putIfAbsent(TEXT_HASHES, new ConcurrentHashMap<ToolExecutionRequest, String>());
            Map<ToolExecutionRequest, String> hashes = parameters.get(TEXT_HASHES);
            hashes.put(request, hash(result.resultText()));
        }
        return answer;
    }

    /**
     * Answers a successful read: a pointer when the model still sees the same text of the same path, else the result
     * itself, tagged so that the next context can be searched for it.
     */
    ToolExecutionResult answer(Object memoryId, String path, boolean force, ToolExecutionResult result) {
        String text = result.resultText();
        String hash = hash(text);
        String pointer = POINTER.formatted(shown(hash));
        if (!force && pointer.length() < text.length() && isVisible(memoryId, new Read(path, hash))) {
            return ToolExecutionResult.builder().resultText(pointer)
                    .attributes(Map.of(READ_PATH, path, POINTER_HASH, hash)).build();
        }
        Map<String, Object> attributes = new HashMap<>(result.attributes());
        attributes.put(READ_PATH, path);
        attributes.put(READ_HASH, hash);
        attributes.put(READ_LENGTH, String.valueOf(text.length()));
        return result.toBuilder().attributes(attributes).build();
    }

    /**
     * Records which reads {@code context}, the messages about to be sent to the model, shows in full, and returns those
     * messages with every pointer whose text is not among them replaced by a note.
     */
    List<ChatMessage> outgoing(Object memoryId, List<ChatMessage> context) {
        Set<Read> reads = new HashSet<>();
        List<ChatMessage> messages = replaceDanglingPointers(context, reads);
        visible.put(String.valueOf(memoryId), Set.copyOf(reads));
        return messages;
    }

    /**
     * {@code context} with every pointer whose text is not shown in full before it replaced by a note, which is never
     * longer than the pointer.
     */
    public static List<ChatMessage> withoutDanglingPointers(List<ChatMessage> context) {
        return replaceDanglingPointers(context, new HashSet<>());
    }

    private static List<ChatMessage> replaceDanglingPointers(List<ChatMessage> context, Set<Read> reads) {
        List<ChatMessage> messages = new ArrayList<>(context.size());
        for (ChatMessage message : context) {
            if (message instanceof ToolExecutionResultMessage result) {
                readShownBy(result).ifPresent(reads::add);
                messages.add(danglingHash(result, reads).map(hash -> withoutPointer(result, hash)).orElse(result));
            } else {
                messages.add(message);
            }
        }
        return messages;
    }

    void forget(Object memoryId) {
        visible.remove(String.valueOf(memoryId));
    }

    private boolean isVisible(Object memoryId, Read read) {
        return visible.getOrDefault(String.valueOf(memoryId), Set.of()).contains(read);
    }

    /**
     * The read a message shows in full: its text is the one that was hashed. Of the messages compaction derives, only a
     * collapsed duplicate counts, which keeps the output and appends how often the call was repeated. Its first
     * characters must still have the hash, so another way to collapse only makes the next read return the text.
     */
    private static Optional<Read> readShownBy(ToolExecutionResultMessage message) {
        String path = attribute(message, READ_PATH);
        String hash = attribute(message, READ_HASH);
        String length = attribute(message, READ_LENGTH);
        if (path == null || hash == null || length == null) {
            return Optional.empty();
        }
        String text = CompactionMessages.text(message);
        if (CompactionMessages.isDerived(message)) {
            if (!CompactionMessages.KIND_COLLAPSED.equals(CompactionMessages.kind(message))) {
                return Optional.empty();
            }
            text = text.substring(0, Math.min(text.length(), Integer.parseInt(length)));
        }
        return hash.equals(hash(text)) ? Optional.of(new Read(path, hash)) : Optional.empty();
    }

    /** The hash a pointer names, when no read before it shows that text. */
    private static Optional<String> danglingHash(ToolExecutionResultMessage message, Set<Read> reads) {
        return Optional.ofNullable(attribute(message, POINTER_HASH))
                .filter(hash -> !reads.contains(new Read(attribute(message, READ_PATH), hash)));
    }

    private static ToolExecutionResultMessage withoutPointer(ToolExecutionResultMessage message, String hash) {
        String shown = shown(hash);
        String text = CompactionMessages.text(message).replace(POINTER.formatted(shown), GONE.formatted(shown));
        return CompactionMessages.replaceToolResult(message, text, CompactionMessages.KIND_PRUNED);
    }

    private static String attribute(ToolExecutionResultMessage message, String name) {
        Object value = message.attributes() == null ? null : message.attributes().get(name);
        return value == null ? null : value.toString();
    }

    private static String shown(String hash) {
        return hash.substring(0, SHOWN_HASH_CHARS);
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
