package dev.omatheusmesmo.qlawkus.agent;

import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.model.NormalizedTokenUsage;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.model.TierPin;
import dev.omatheusmesmo.qlawkus.model.TokenUsageNormalizer;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkiverse.langchain4j.runtime.aiservice.ChatEvent;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * Streams an agent turn as typed {@link AgentEvent}s: the reply text plus the start and end of every
 * tool call and a closing summary.
 *
 * <p>
 * It is built on the AI service's own event stream rather than on {@code GuardedToolExecutors}'
 * executor decorators because those only see the {@code @QlawTool} extension tools, while the tools
 * declared on {@code @RegisterAiService(tools = ...)} run through the framework's executors. The
 * stream reports both kinds from one place, with the conversation known.
 *
 * <p>
 * Tool results never enter an event. Each tool event is also fired as a {@link ToolActivityEvent}
 * so a channel that only needs to observe, not consume, can do so.
 */
@ApplicationScoped
public class AgentStream {

    private final AgentService agent;
    private final Event<ToolActivityEvent> activity;
    private final SecretRedactor redactor;
    private final AgentDeliveryContext delivery;
    private final StreamedToolContext streamedTools;
    private final ReplyLanguageResolver languages;
    private final ConversationLifecycle lifecycle;
    private final TaskLedgers ledgers;
    private final TurnRegistry turns;
    private final VerificationNotice notice;
    private final ConversationTurnGate gate;
    private final TokenUsageNormalizer normalizer;

    @Inject
    public AgentStream(AgentService agent, Event<ToolActivityEvent> activity, SecretRedactor redactor,
            AgentDeliveryContext delivery, StreamedToolContext streamedTools, ReplyLanguageResolver languages,
            ConversationLifecycle lifecycle, TaskLedgers ledgers, TurnRegistry turns,
            VerificationNotice notice, ConversationTurnGate gate, TokenUsageNormalizer normalizer) {
        this.gate = gate;
        this.normalizer = normalizer;
        this.agent = agent;
        this.activity = activity;
        this.redactor = redactor;
        this.delivery = delivery;
        this.streamedTools = streamedTools;
        this.languages = languages;
        this.lifecycle = lifecycle;
        this.ledgers = ledgers;
        this.turns = turns;
        this.notice = notice;
    }

    public AgentStream(AgentService agent, Event<ToolActivityEvent> activity, SecretRedactor redactor,
            AgentDeliveryContext delivery, StreamedToolContext streamedTools, ReplyLanguageResolver languages,
            ConversationLifecycle lifecycle, TaskLedgers ledgers, TurnRegistry turns,
            VerificationNotice notice, ConversationTurnGate gate) {
        this(agent, activity, redactor, delivery, streamedTools, languages, lifecycle, ledgers, turns, notice, gate,
                TokenUsageNormalizer.defaults());
    }

    public AgentStream(AgentService agent, Event<ToolActivityEvent> activity, SecretRedactor redactor,
            AgentDeliveryContext delivery, StreamedToolContext streamedTools, ReplyLanguageResolver languages,
            ConversationLifecycle lifecycle, TaskLedgers ledgers, TurnRegistry turns,
            VerificationNotice notice) {
        this(agent, activity, redactor, delivery, streamedTools, languages, lifecycle, ledgers, turns, notice,
                new ConversationTurnGate(), TokenUsageNormalizer.defaults());
    }

    public Multi<AgentEvent> stream(String conversationId, String message) {
        return stream(conversationId, message, AgentReplyStyle.DEFAULT);
    }

    /** Applies presentation instructions to this turn's system prompt, never to the user's message. */
    public Multi<AgentEvent> stream(String conversationId, String message, AgentReplyStyle replyStyle) {
        return Multi.createFrom().deferred(() -> open(conversationId,
                new Prompt(message, () -> languages.resolve(conversationId, message, replyStyle), Optional.empty()),
                TurnId.next(), delivery.snapshot()));
    }

    /** A channel that already resolved the turn policy uses this path, even for an unknown language. */
    public Multi<AgentEvent> streamPrepared(String conversationId, String message, AgentReplyStyle replyStyle) {
        return Multi.createFrom().deferred(() -> open(conversationId,
                new Prompt(message, () -> replyStyle, Optional.empty()), TurnId.next(), delivery.snapshot()));
    }

    /**
     * Streams a turn whose tools run with {@code origin} as their delivery context, whatever the calling
     * thread carries. The caller's own delivery context is restored before this returns, so the thread
     * that subscribes is left as it was found.
     */
    public Multi<AgentEvent> stream(String conversationId, String message, AgentDeliveryContext.Snapshot origin) {
        return stream(conversationId, message, origin, TurnId.next());
    }

    /**
     * Like {@link #stream(String, String, AgentDeliveryContext.Snapshot)}, with a turn id the caller chose, so
     * {@link TurnRegistry#cancel} can stop the turn while it runs. A turn that is cancelled ends with an
     * {@link AgentEvent.Cancelled} in place of the {@link AgentEvent.Done}.
     */
    public Multi<AgentEvent> stream(String conversationId, String message, AgentDeliveryContext.Snapshot origin,
            String turnId) {
        return stream(conversationId, message, origin, turnId, Optional.empty());
    }

    /** The same turn with every model call it makes kept on {@code tier}, when the request named one. */
    public Multi<AgentEvent> stream(String conversationId, String message, AgentDeliveryContext.Snapshot origin,
            String turnId, Optional<String> tier) {
        return Multi.createFrom().deferred(() -> open(conversationId,
                new Prompt(message, () -> languages.resolve(conversationId, message, AgentReplyStyle.DEFAULT), tier),
                turnId, origin));
    }

    private record Prompt(String message, Supplier<AgentReplyStyle> replyStyle, Optional<String> tier) {
    }

    private Multi<AgentEvent> open(String conversationId, Prompt prompt, String turnId,
            AgentDeliveryContext.Snapshot ambient) {
        TurnRegistry.Handle handle = turns.open(turnId);
        return gate.acquire(conversationId, () -> {
        }, handle.cancellation())
                .onItem().transformToMulti(permit -> {
                    if (permit == null) {
                        return Multi.createFrom().<AgentEvent> item(new AgentEvent.Cancelled(0));
                    }
                    Multi<AgentEvent> turn = Multi.createFrom()
                            .deferred(() -> startTurn(conversationId, prompt, turnId, handle, permit, ambient));
                    return (permit.queued() ? turn.runSubscriptionOn(Infrastructure.getDefaultWorkerPool()) : turn)
                            .onTermination().invoke(permit::release);
                }).onTermination().invoke(() -> turns.close(turnId));
    }

    private Multi<AgentEvent> startTurn(String conversationId, Prompt prompt, String turnId,
            TurnRegistry.Handle handle, ConversationTurnGate.Permit permit, AgentDeliveryContext.Snapshot ambient) {
        AgentDeliveryContext.Snapshot previous = delivery.snapshot();
        delivery.restore(ambient);
        try {
            if (handle.cancelled()) {
                return Multi.createFrom().item(new AgentEvent.Cancelled(0));
            }
            AgentReplyStyle resolved = prompt.replyStyle().get();
            if (handle.cancelled()) {
                return Multi.createFrom().item(new AgentEvent.Cancelled(0));
            }
            return openNow(conversationId, prompt, resolved, turnId, handle, permit);
        } catch (RuntimeException e) {
            permit.release();
            throw e;
        } finally {
            delivery.restore(previous);
        }
    }

    private Multi<AgentEvent> openNow(String conversationId, Prompt prompt, AgentReplyStyle replyStyle,
            String turnId, TurnRegistry.Handle handle, ConversationTurnGate.Permit permit) {
        String message = prompt.message();
        AgentTurn logged = AgentTurn
                .open(turnId, conversationId, AgentTurn.channelOf(conversationId, delivery), true, replyStyle)
                .request(message);
        ledgers.turnStarted(conversationId, message);
        notice.begin(conversationId);
        Turn turn = new Turn(conversationId, logged);
        lifecycle.beforeTurn(conversationId);
        streamedTools.capture(conversationId);
        Multi<ChatEvent> events;
        try (AgentTurn.Binding ignored = logged.bind()) {
            events = prompt.tier()
                    .map(tier -> agent.chatEvents(conversationId, message, TierPin.to(tier)))
                    .orElseGet(() -> agent.chatEvents(conversationId, message));
        } catch (RuntimeException e) {
            logged.close("error", FailureSummary.of(e, redactor::redact));
            ledgers.turnFinished(conversationId, "error");
            streamedTools.release(conversationId);
            lifecycle.afterTurn(conversationId);
            permit.release();
            if (!ConversationId.isCrew(conversationId)) {
                Optional<String> reply = ModelProblems.ownerReply(conversationId, e);
                if (reply.isPresent()) {
                    return answered(notice.append(conversationId, reply.get()), turn);
                }
            }
            throw e;
        }
        AtomicReference<Boolean> stopped = new AtomicReference<>(Boolean.FALSE);
        Multi<Optional<ChatEvent>> merged = Multi.createBy().merging().streams(
                events.map(Optional::of).onCompletion().continueWith(Optional.empty()),
                Uni.createFrom().completionStage(handle.cancellation()).toMulti()
                        .map(signal -> Optional.<ChatEvent> empty()));
        return merged.select().first(item -> {
            if (item.isPresent()) {
                return true;
            }
            stopped.set(handle.cancelled());
            return false;
        })
                .map(Optional::get)
                .onItem().transformToIterable(turn::translate)
                .onCompletion().switchTo(() -> stopped.get() ? Multi.createFrom().iterable(turn.cancelled())
                        : ending(() -> Multi.createFrom().iterable(turn.closing())))
                .onTermination().invoke((failure, cancelled) -> {
                    String outcome = AgentTurn.outcomeOf(failure, cancelled || handle.cancelled());
                    logged.close(outcome, failure == null ? null : FailureSummary.of(failure, redactor::redact));
                    ledgers.turnFinished(conversationId, outcome);
                    streamedTools.release(conversationId);
                    lifecycle.afterTurn(conversationId);
                    permit.release();
                })
                .onFailure(failure -> !ConversationId.isCrew(conversationId))
                .recoverWithMulti(failure -> ModelProblems.ownerReply(conversationId, failure)
                        .map(reply -> ending(() -> answered(notice.append(conversationId, reply), turn)))
                        .orElseGet(() -> Multi.createFrom().failure(failure)));
    }

    /**
     * The end of a reply. The model client calls back on a thread that must not block, so a notice that has to read
     * the files of a project is written on a worker.
     */
    private Multi<AgentEvent> ending(Supplier<Multi<AgentEvent>> events) {
        Multi<AgentEvent> end = Multi.createFrom().deferred(events::get);
        return notice.readsFiles() ? end.runSubscriptionOn(Infrastructure.getDefaultWorkerPool()) : end;
    }

    private static Multi<AgentEvent> answered(String reply, Turn turn) {
        return Multi.createFrom().items(new AgentEvent.Text(reply), turn.done().getFirst());
    }

    private final class Turn {

        private final String conversationId;
        private final AgentTurn logged;
        private final long startedAt = System.nanoTime();
        private final AtomicInteger sequence = new AtomicInteger();
        private final AtomicInteger toolCalls = new AtomicInteger();
        private final AtomicReference<Integer> inputTokens = new AtomicReference<>();
        private final AtomicReference<Integer> outputTokens = new AtomicReference<>();
        private final AtomicReference<List<String>> recalled = new AtomicReference<>(List.of());
        private final Map<String, Deque<Pending>> pending = new ConcurrentHashMap<>();

        private Turn(String conversationId, AgentTurn logged) {
            this.conversationId = conversationId;
            this.logged = logged;
        }

        List<AgentEvent> translate(ChatEvent event) {
            List<AgentEvent> out = new ArrayList<>(1);
            if (event instanceof ChatEvent.PartialResponseEvent partial) {
                out.add(new AgentEvent.Text(partial.getChunk()));
            } else if (event instanceof ChatEvent.BeforeToolExecutionEvent before) {
                out.add(publish(started(before)));
            } else if (event instanceof ChatEvent.ToolExecutedEvent executed) {
                out.add(publish(finished(executed)));
            } else if (event instanceof ChatEvent.ChatCompletedEvent completed) {
                recordUsage(completed);
            } else if (event instanceof ChatEvent.ContentFetchedEvent fetched) {
                recalled.set(RecalledFacts.idsIn(fetched.getContent()));
            }
            return out;
        }

        List<AgentEvent> cancelled() {
            return List.of(new AgentEvent.Cancelled(millisSince(startedAt)));
        }

        List<AgentEvent> closing() {
            List<AgentEvent> events = new ArrayList<>(2);
            notice.line(conversationId).ifPresent(line -> events.add(new AgentEvent.Text("\n\n" + line)));
            events.addAll(done());
            return events;
        }

        List<AgentEvent> done() {
            return List.of(new AgentEvent.Done(inputTokens.get(), outputTokens.get(), toolCalls.get(),
                    millisSince(startedAt), recalled.get()));
        }

        private AgentEvent.ToolStart started(ChatEvent.BeforeToolExecutionEvent before) {
            var request = before.getRequest();
            String id = hasText(request.id()) ? request.id() : "call-" + sequence.incrementAndGet();
            pending.computeIfAbsent(key(request.id(), request.name()), k -> new ConcurrentLinkedDeque<>())
                    .addLast(new Pending(id, System.nanoTime()));
            toolCalls.incrementAndGet();
            logged.tool(request.name());
            return new AgentEvent.ToolStart(id, request.name(),
                    ToolProgress.VERBOSE.detail(redactor.redact(request.arguments())));
        }

        private AgentEvent.ToolEnd finished(ChatEvent.ToolExecutedEvent executed) {
            var execution = executed.getExecution();
            var request = execution.request();
            Deque<Pending> queue = pending.get(key(request.id(), request.name()));
            Pending start = queue == null ? null : queue.pollFirst();
            String id = start != null ? start.id() : "call-" + sequence.incrementAndGet();
            long durationMs = execution.duration() != null ? execution.duration().toMillis()
                    : start != null ? millisSince(start.startedAt()) : 0L;
            return new AgentEvent.ToolEnd(id, request.name(), !execution.hasFailed(), durationMs);
        }

        private void recordUsage(ChatEvent.ChatCompletedEvent completed) {
            var response = completed.getChatResponse();
            var usage = response == null ? null : response.tokenUsage();
            if (usage != null) {
                NormalizedTokenUsage normalized = normalizer.normalize(usage);
                inputTokens.set(normalized.inputTokens());
                outputTokens.set(normalized.outputTokens());
                logged.usage(normalized.inputTokens(), normalized.outputTokens());
                logged.cachedInput(normalized.cachedInputTokens());
                logged.cacheWriteInput(normalized.cacheWriteInputTokens());
                logged.thinking(normalized.thinkingTokens());
            }
            ServedTier.of(response).ifPresent(logged::tier);
        }

        private AgentEvent publish(AgentEvent.ToolEvent event) {
            try {
                activity.fire(new ToolActivityEvent(conversationId, event));
            } catch (RuntimeException e) {
                Log.warnf(e, "A tool activity observer failed for %s", event.name());
            }
            return event;
        }
    }

    private record Pending(String id, long startedAt) {
    }

    private static String key(String id, String name) {
        return hasText(id) ? id : "name:" + name;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static long millisSince(long nanoStart) {
        return (System.nanoTime() - nanoStart) / 1_000_000L;
    }
}
