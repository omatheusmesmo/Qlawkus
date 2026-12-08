package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.time.Duration;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.messaging.TurnOutcome;
import discord4j.core.object.emoji.Emoji;
import discord4j.core.object.entity.Message;
import io.quarkus.logging.Log;
import reactor.core.publisher.Mono;

/**
 * The reactions on the owner's message while a turn runs: the waiting mark when it starts, the working mark once it
 * runs past the delay, and at the end the done mark, which stays. A failed turn ends with the failed mark and an
 * ignored message loses its reaction. Each mark is the brand's application emoji, or a Unicode emoji when that mark
 * was not uploaded; the failed mark has no Unicode stand-in, since the failure notice already says it.
 *
 * <p>
 * Discord adds and removes one reaction per call, so each change adds the new reaction before removing the old
 * one, and the changes are chained so they reach Discord in order. A refused reaction (a channel without the Add
 * Reactions permission) is logged and never fails the turn.
 */
final class DiscordTurnReactions {

    static final Emoji ACKNOWLEDGED_FALLBACK = Emoji.unicode("👀");
    static final Emoji WRITING_FALLBACK = Emoji.unicode("✍️");
    static final Emoji DONE_FALLBACK = Emoji.unicode("✅");

    private final Message message;
    private final DiscordAppEmojis emojis;
    private Emoji current;
    private boolean finished;
    private Mono<Void> pending = Mono.empty();

    private DiscordTurnReactions(Message message, DiscordAppEmojis emojis) {
        this.message = message;
        this.emojis = emojis;
    }

    static DiscordTurnReactions start(Message message, DiscordAppEmojis emojis, Duration writingDelay) {
        DiscordTurnReactions reactions = new DiscordTurnReactions(message, emojis);
        reactions.begin(writingDelay);
        return reactions;
    }

    private synchronized void begin(Duration writingDelay) {
        show(mark(BrandMarks.WAITING, ACKNOWLEDGED_FALLBACK));
        Mono.delay(writingDelay).subscribe(ignored -> writing());
    }

    /**
     * Shows the working mark, unless the turn already ended: the delay is never cancelled, so a tick that fires, or
     * waits on this lock, after {@link #finish} must be dropped rather than land after the final reaction.
     */
    private synchronized void writing() {
        if (!finished) {
            show(mark(BrandMarks.WORKING, WRITING_FALLBACK));
        }
    }

    /**
     * Sets the final reaction. A {@code null} outcome is a turn whose reply could not be delivered, which ends like a
     * failed one.
     */
    synchronized void finish(TurnOutcome outcome) {
        if (finished) {
            return;
        }
        finished = true;
        Optional<Emoji> last = switch (outcome == null ? TurnOutcome.FAILED : outcome) {
            case ANSWERED -> Optional.of(mark(BrandMarks.DONE, DONE_FALLBACK));
            case FAILED -> emojis.reaction(BrandMarks.FAILED);
            case IGNORED -> Optional.empty();
        };
        last.ifPresentOrElse(this::show, this::clear);
    }

    private Emoji mark(String mark, Emoji fallback) {
        return emojis.reaction(mark).orElse(fallback);
    }

    private void show(Emoji next) {
        Emoji previous = current;
        current = next;
        enqueue(Mono.defer(() -> message.addReaction(next)).onErrorResume(DiscordTurnReactions::refused)
                .then(previous == null ? Mono.empty() : remove(previous)));
    }

    private void clear() {
        if (current != null) {
            enqueue(remove(current));
            current = null;
        }
    }

    private Mono<Void> remove(Emoji emoji) {
        return Mono.defer(() -> message.removeSelfReaction(emoji)).onErrorResume(DiscordTurnReactions::refused);
    }

    private void enqueue(Mono<Void> change) {
        pending = pending.then(change).cache();
        pending.subscribe();
    }

    private static Mono<Void> refused(Throwable failure) {
        Log.debugf("Discord: reaction refused: %s", failure.getMessage());
        return Mono.empty();
    }
}
