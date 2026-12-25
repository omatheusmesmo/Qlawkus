package dev.omatheusmesmo.qlawkus.messaging.session;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionLifecycle;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Owner commands to create, list, resume, close and inspect sessions. They are handled before the model
 * sees the message.
 */
@ApplicationScoped
public class SessionCommands {

    private static final Pattern COMMAND = Pattern.compile(
            "(?is)^/(new|sessions|resume|close|context)(?:@[\\w-]+)?(?:\\s+(.*))?$");
    private static final String NOT_AUTHORIZED = "Not authorized.";
    private static final String MAIN_CANNOT_CLOSE = "The main session cannot be closed.";

    private final SessionStore store;
    private final SessionResolver resolver;
    private final ProviderRegistry providers;
    private final AgentConfig config;
    private final WorkingMemoryStore transcripts;
    private final SessionCompactionTracker compaction;
    private ConcurrentHashMap<String, String> pendingClose = new ConcurrentHashMap<>();
    private final int ownerContextWindow;

    @Inject
    public SessionCommands(
            SessionStore store,
            SessionResolver resolver,
            ProviderRegistry providers,
            AgentConfig config,
            WorkingMemoryStore transcripts,
            SessionCompactionTracker compaction,
            @ConfigProperty(name = "quarkus.langchain4j.compaction.profiles.\"owner\".budget.context-window",
                    defaultValue = "32000")
            int ownerContextWindow) {
        this.store = store;
        this.resolver = resolver;
        this.providers = providers;
        this.config = config;
        this.transcripts = transcripts;
        this.compaction = compaction;
        this.ownerContextWindow = ownerContextWindow;
    }

    SessionCommands(
            SessionStore store,
            SessionResolver resolver,
            ProviderRegistry providers,
            AgentConfig config,
            WorkingMemoryStore transcripts,
            SessionCompactionTracker compaction,
            int ownerContextWindow,
            ConcurrentHashMap<String, String> pendingClose) {
        this.store = store;
        this.resolver = resolver;
        this.providers = providers;
        this.config = config;
        this.transcripts = transcripts;
        this.compaction = compaction;
        this.ownerContextWindow = ownerContextWindow;
        this.pendingClose = pendingClose;
    }

    public static boolean isCommand(String text) {
        return text != null && COMMAND.matcher(text.strip()).matches();
    }

    public static boolean isSessionsOverview(String text) {
        if (text == null) {
            return false;
        }
        Matcher matcher = COMMAND.matcher(text.strip());
        return matcher.matches() && "sessions".equalsIgnoreCase(matcher.group(1))
                && (matcher.group(2) == null || matcher.group(2).isBlank());
    }

    public static boolean isSessionsTextList(String text) {
        if (text == null) {
            return false;
        }
        Matcher matcher = COMMAND.matcher(text.strip());
        return matcher.matches() && "sessions".equalsIgnoreCase(matcher.group(1))
                && "all".equalsIgnoreCase(matcher.group(2));
    }

    public SessionCommandResult handle(MessagingMessage message, Predicate<MessagingMessage> authorized) {
        if (!authorized.test(message)) {
            return SessionCommandResult.forMessage(NOT_AUTHORIZED, message);
        }
        Matcher matcher = COMMAND.matcher(message.text().strip());
        if (!matcher.matches()) {
            return SessionCommandResult.forMessage("Unknown session command.", message);
        }
        String verb = matcher.group(1).toLowerCase(Locale.ROOT);
        String args = matcher.group(2) == null ? "" : matcher.group(2).strip();
        return switch (verb) {
            case "new" -> handleNew(message, args);
            case "sessions" -> SessionCommandResult.forMessage(handleSessions(), message);
            case "resume" -> handleResume(message, args);
            case "close" -> SessionCommandResult.forMessage(handleClose(message, args), message);
            case "context" -> SessionCommandResult.forMessage(handleContext(message), message);
            default -> SessionCommandResult.forMessage("Unknown session command.", message);
        };
    }

    private SessionCommandResult handleNew(MessagingMessage message, String args) {
        boolean ephemeral = false;
        String titlePart = args;
        if (titlePart.toLowerCase(Locale.ROOT).startsWith("temp ")) {
            ephemeral = true;
            titlePart = titlePart.substring(5).strip();
        } else if ("temp".equalsIgnoreCase(titlePart)) {
            ephemeral = true;
            titlePart = "";
        }
        Instant now = Instant.now();
        String id = "task-" + UUID.randomUUID();
        String title = titlePart.isBlank() ? defaultTitle(id) : titlePart;
        Lifetime lifetime = ephemeral ? Lifetime.EPHEMERAL : Lifetime.PERSISTENT;
        Duration ttl = ephemeral ? Duration.ofMinutes(config.contextTtlMinutes()) : null;
        String[] replyChatId = new String[] { message.replyChatId() };
        SessionBinding place = providers.nativeThreadSessionsOf(message.providerId())
                .flatMap(nativeThreads -> nativeThreads.placeForNew(message, title))
                .map(nativePlace -> {
                    replyChatId[0] = nativePlace.replyChatId();
                    return nativePlace.binding();
                })
                .orElseGet(() -> bindingOf(message));
        clearPendingClose(place);
        detachPlace(place, now);
        Session session = new Session(id, SessionKind.TASK, SessionStatus.ACTIVE, lifetime, ttl, title, null, null,
                now, now, now, null, null, List.of());
        store.save(session.withBinding(place, now));
        Optional<String> replyThread = Optional.ofNullable(place.threadId())
                .filter(threadId -> replyChatId[0].equals(place.chatId()));
        return new SessionCommandResult(
                "Now in \"" + title + "\". /sessions to switch.",
                replyChatId[0], replyThread);
    }

    private String handleSessions() {
        List<Session> listed = openSessions(store);
        if (listed.isEmpty()) {
            return "No recorded sessions yet. Send /new [title] to start one.";
        }
        StringBuilder text = new StringBuilder("Sessions:\n");
        int index = 1;
        for (Session session : listed) {
            text.append(index++).append(". ").append(line(session)).append('\n');
        }
        return text.toString().strip();
    }

    private SessionCommandResult handleResume(MessagingMessage message, String args) {
        if (args.isBlank()) {
            return SessionCommandResult.forMessage("Usage: /resume <number or title prefix>.", message);
        }
        List<Session> listed = openSessions(store);
        Optional<Session> chosen = resolveChoice(listed, args);
        if (chosen.isEmpty()) {
            return SessionCommandResult.forMessage("No session matches \"" + args + "\".\n" + handleSessions(),
                    message);
        }
        Instant now = Instant.now();
        SessionBinding place = bindingOf(message);
        clearPendingClose(place);
        detachPlace(place, now);
        store.save(chosen.get().withBinding(place, now));
        String label = chosen.get().title() == null ? chosen.get().id() : chosen.get().title();
        return SessionCommandResult.forMessage("Now in \"" + label + "\". /sessions to switch.", message);
    }

    private String handleClose(MessagingMessage message, String args) {
        SessionBinding place = bindingOf(message);
        String placeKey = placeKey(place);
        boolean confirm;
        String selector;
        if (args.equalsIgnoreCase("confirm")) {
            if (pendingClose.containsKey(placeKey)) {
                confirm = true;
                selector = "";
            } else {
                confirm = false;
                selector = args;
            }
        } else if (args.toLowerCase(Locale.ROOT).endsWith(" confirm") && args.length() > " confirm".length()) {
            String candidateSelector = args.substring(0, args.length() - " confirm".length()).strip();
            List<Session> listed = openSessions(store);
            boolean selectorMatchesSession = resolveChoice(listed, candidateSelector).isPresent();
            boolean fullArgMatchesSession = listed.stream()
                    .anyMatch(session -> args.strip().equalsIgnoreCase(session.id())
                            || (session.title() != null && args.strip().equalsIgnoreCase(session.title())));
            if (selectorMatchesSession && !fullArgMatchesSession) {
                confirm = true;
                selector = candidateSelector;
            } else {
                confirm = false;
                selector = args;
            }
        } else {
            confirm = false;
            selector = args;
        }
        Optional<Session> target = selector.isBlank()
                ? store.findByBinding(place.providerId(), place.chatId(), place.threadId())
                : resolveChoice(openSessions(store), selector);
        if (target.isEmpty()) {
            return "No session to close.\n" + handleSessions();
        }
        if (isMain(target.get())) {
            return MAIN_CANNOT_CLOSE;
        }
        if (!confirm) {
            pendingClose.put(placeKey, target.get().id());
            String label = target.get().title() == null ? target.get().id() : target.get().title();
            String hint = selector.isBlank() ? "/close confirm" : "/close " + selector + " confirm";
            return "Send " + hint + " to close \"" + label + "\" (" + target.get().id() + ").";
        }
        String pending = pendingClose.get(placeKey);
        if (pending == null) {
            return "Nothing waiting to close. Try /close first.";
        }
        if (!pending.equals(target.get().id())) {
            return "Confirmation expired. Try /close again.";
        }
        pendingClose.remove(placeKey);
        Instant now = Instant.now();
        transcripts.archiveMessages(target.get().id());
        store.save(target.get().closed("owner", now));
        String label = target.get().title() == null ? target.get().id() : target.get().title();
        return "Closed \"" + label + "\" (" + target.get().id() + ").";
    }

    private String handleContext(MessagingMessage message) {
        Session current = currentSession(message);
        int used = compaction.snapshot(current.id())
                .map(SessionCompactionTracker.SessionSnapshot::tokensInWindow)
                .orElse(estimateTokens(current.id()));
        int limit = compaction.snapshot(current.id())
                .map(SessionCompactionTracker.SessionSnapshot::windowLimit)
                .filter(value -> value > 0)
                .orElse(ownerContextWindow);
        int percent = limit <= 0 ? 0 : Math.min(100, used * 100 / limit);
        Duration idle = Duration.between(current.lastActivityAt(), Instant.now());
        int compactions = compaction.snapshot(current.id())
                .map(SessionCompactionTracker.SessionSnapshot::compactionCount)
                .orElse(0);
        String lastCompaction = compaction.snapshot(current.id())
                .map(SessionCompactionTracker.SessionSnapshot::lastCompactionAt)
                .map(at -> SessionLifecycle.idleText(Duration.between(at, Instant.now())) + " ago")
                .orElse("never");
        String title = current.title() == null ? current.id() : current.title();
        StringBuilder text = new StringBuilder();
        text.append("Session: ").append(title).append('\n');
        text.append("Kind: ").append(current.kind().name().toLowerCase(Locale.ROOT));
        text.append(", lifetime: ").append(current.lifetime().name().toLowerCase(Locale.ROOT));
        text.append(", status: ").append(current.status().name().toLowerCase(Locale.ROOT)).append('\n');
        text.append("Window: ").append(used).append(" / ").append(limit).append(" tokens (").append(percent)
                .append("%)\n");
        text.append("Compactions: ").append(compactions).append(" (last ").append(lastCompaction).append(")\n");
        text.append("Idle: ").append(SessionLifecycle.idleText(idle)).append('\n');
        text.append("Summary: ").append(current.summary() != null && !current.summary().isBlank() ? "yes" : "no");
        return text.toString();
    }

    private Session currentSession(MessagingMessage message) {
        return resolver.resolve(SessionRequest.chat(message.providerId(), message.chatId(), message.threadId()));
    }

    /** Keep the same task numbers on cards and in text, with main always available at the end. */
    static List<Session> openSessions(SessionStore store) {
        return store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED).stream()
                .filter(session -> session.kind() != SessionKind.CREW && session.kind() != SessionKind.SYSTEM)
                .sorted(Comparator.comparing(session -> session.kind() == SessionKind.MAIN))
                .toList();
    }

    private Optional<Session> resolveChoice(List<Session> listed, String args) {
        if (args.isBlank()) {
            return Optional.empty();
        }
        String id = args.strip();
        Optional<Session> byId = listed.stream().filter(session -> session.id().equalsIgnoreCase(id)).findFirst();
        if (byId.isPresent()) {
            return byId;
        }
        try {
            int number = Integer.parseInt(args);
            if (number >= 1 && number <= listed.size()) {
                return Optional.of(listed.get(number - 1));
            }
        } catch (NumberFormatException ignored) {
        }
        String prefix = args.toLowerCase(Locale.ROOT);
        List<Session> matches = listed.stream()
                .filter(session -> session.title() != null
                        && session.title().toLowerCase(Locale.ROOT).startsWith(prefix))
                .toList();
        if (matches.size() == 1) {
            return Optional.of(matches.getFirst());
        }
        return Optional.empty();
    }

    private void detachPlace(SessionBinding place, Instant now) {
        store.findByBinding(place.providerId(), place.chatId(), place.threadId())
                .ifPresent(session -> store.save(
                        session.withoutBinding(place.providerId(), place.chatId(), place.threadId(), now)));
    }

    private static SessionBinding bindingOf(MessagingMessage message) {
        String thread = message.threadId();
        if (thread != null && thread.isBlank()) {
            thread = null;
        }
        return new SessionBinding(message.providerId(), message.chatId(), thread);
    }

    private void clearPendingClose(SessionBinding place) {
        pendingClose.remove(placeKey(place));
    }

    private static String placeKey(SessionBinding place) {
        return place.providerId() + ':' + place.chatId() + ':' + (place.threadId() == null ? "" : place.threadId());
    }

    private static String defaultTitle(String id) {
        String tail = id.length() > 13 ? id.substring(0, 13) : id;
        return "Task " + tail;
    }

    private static String line(Session session) {
        Duration idle = Duration.between(session.lastActivityAt(), Instant.now());
        String title = session.title() == null ? session.id() : session.title();
        String binding = session.bindings().isEmpty() ? "unbound"
                : bindingLine(session.bindings().getFirst());
        return title + " (" + session.kind().name().toLowerCase(Locale.ROOT) + ", "
                + session.lifetime().name().toLowerCase(Locale.ROOT) + ", "
                + session.status().name().toLowerCase(Locale.ROOT) + ", idle "
                + SessionLifecycle.idleText(idle) + ", " + binding + ")";
    }

    private static String bindingLine(SessionBinding binding) {
        if (binding.threadId() == null || binding.threadId().isBlank()) {
            return binding.providerId() + ':' + binding.chatId();
        }
        return binding.providerId() + ':' + binding.chatId() + "/thread:" + binding.threadId();
    }

    private int estimateTokens(String memoryId) {
        return transcripts.getMessages(memoryId).stream()
                .mapToInt(message -> message.toString().length() / 4 + 1)
                .sum();
    }

    private static boolean isMain(Session session) {
        return session.kind() == SessionKind.MAIN || ConversationId.SHARED.equals(session.id())
                || ConversationId.REST.equals(session.id());
    }
}
