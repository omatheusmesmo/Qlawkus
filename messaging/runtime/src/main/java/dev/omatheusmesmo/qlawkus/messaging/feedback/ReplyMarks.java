package dev.omatheusmesmo.qlawkus.messaging.feedback;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedbacks;
import dev.omatheusmesmo.qlawkus.feedback.UnknownTurnException;
import dev.omatheusmesmo.qlawkus.messaging.SentMessage;
import dev.omatheusmesmo.qlawkus.session.UnknownSessionException;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * Turns a reaction in a chat into the owner's mark on the reply. A reaction names a message only, so the messages each
 * reply became are kept, ids alone, in {@code messaging/reply-marks.json} under the state root: the owner may react hours
 * later, after a restart. The file is bounded and may be lost: a reaction to a message it does not hold does nothing.
 */
@ApplicationScoped
public class ReplyMarks {

    static final int MAX_MESSAGES = 1_000;
    static final Duration MAX_AGE = Duration.ofDays(30);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ReplyFeedbacks feedbacks;
    private final Path file;
    private final Clock clock;
    private final Map<Place, Reply> replies = new LinkedHashMap<>();

    @Inject
    ReplyMarks(ReplyFeedbacks feedbacks, AgentConfig config) {
        this(feedbacks, Path.of(config.state().root(), "messaging", "reply-marks.json"), Clock.systemUTC());
    }

    ReplyMarks(ReplyFeedbacks feedbacks, Path file, Clock clock) {
        this.feedbacks = feedbacks;
        this.file = file;
        this.clock = clock;
        load();
    }

    /** Keeps which messages show the reply of a turn. It never fails: the reply is already delivered. */
    public synchronized void remember(String providerId, List<SentMessage> messages, String sessionId, String turnId) {
        Reply reply = new Reply(sessionId, turnId, clock.instant());
        messages.forEach(message -> replies.put(new Place(providerId, message.chatId(), message.messageId()), reply));
        prune();
        try {
            save();
        } catch (IOException | RuntimeException e) {
            Log.warnf("Which messages show a reply could not be saved, so a reaction to them does nothing after a restart: %s",
                    e.getMessage());
        }
    }

    /** Marks the reply the message shows, or takes the mark away. A message that shows none is left alone. */
    public synchronized void apply(ReplyReaction reaction) {
        find(new Place(reaction.providerId(), reaction.chatId(), reaction.messageId())).ifPresent(reply -> {
            try {
                reaction.given().ifPresentOrElse(rating -> feedbacks.rate(reply.sessionId(), reply.turnId(), rating),
                        () -> takeAway(reply, reaction.taken()));
            } catch (UnknownTurnException | UnknownSessionException e) {
                Log.debugf("Reaction left alone: %s", e.getMessage());
            }
        });
    }

    /** Going from one thumb to the other can arrive as the new one given and then the old one taken: the new one stays. */
    private void takeAway(Reply reply, Optional<Rating> taken) {
        feedbacks.find(reply.sessionId(), reply.turnId())
                .filter(mark -> taken.isEmpty() || taken.get() == mark.rating())
                .ifPresent(mark -> feedbacks.remove(reply.sessionId(), reply.turnId()));
    }

    private Optional<Reply> find(Place place) {
        return Optional.ofNullable(replies.get(place));
    }

    private void prune() {
        Instant oldest = clock.instant().minus(MAX_AGE);
        replies.values().removeIf(reply -> reply.sentAt().isBefore(oldest));
        Iterator<Place> places = replies.keySet().iterator();
        for (int extra = replies.size() - MAX_MESSAGES; extra > 0; extra--) {
            places.next();
            places.remove();
        }
    }

    private void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            for (JsonNode node : JSON.readTree(Files.readString(file)).path("messages")) {
                replies.put(new Place(node.path("provider").asString(), node.path("chat").asString(),
                        node.path("message").asString()),
                        new Reply(node.path("session").asString(), node.path("turn").asString(),
                                Instant.parse(node.path("sentAt").asString())));
            }
            prune();
        } catch (IOException | RuntimeException e) {
            replies.clear();
            Log.warnf("%s cannot be read, so reactions to earlier replies do nothing: %s", file, e.getMessage());
        }
    }

    private void save() throws IOException {
        var root = JSON.createObjectNode();
        ArrayNode messages = root.putArray("messages");
        replies.forEach((place, reply) -> messages.addObject()
                .put("provider", place.providerId()).put("chat", place.chatId()).put("message", place.messageId())
                .put("session", reply.sessionId()).put("turn", reply.turnId()).put("sentAt", reply.sentAt().toString()));
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, JSON.writeValueAsString(root));
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private record Place(String providerId, String chatId, String messageId) {
    }

    private record Reply(String sessionId, String turnId, Instant sentAt) {
    }
}
