package dev.omatheusmesmo.qlawkus.agent;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.SoulEngine;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.usage.SpendLimitReachedException;

/**
 * Thin core wrapper around the declarative {@link QlawkusAgent}. Computes the dynamic soul
 * (system message) via {@link SoulEngine} and feeds it to the agent, so callers (messaging,
 * OAuth retry) only need {@code chat(memoryId, message)} and stay decoupled from soul/@V details.
 * This is the entry point messaging takes, so it opens the turn that its log line describes.
 */
@ApplicationScoped
public class AgentRunner {

    private final QlawkusAgent agent;
    private final SoulEngine soulEngine;
    private final AgentDeliveryContext delivery;
    private final SecretRedactor redactor;
    private final ReplyLanguageResolver languages;
    private final ConversationLifecycle lifecycle;
    private final TaskLedgers ledgers;
    private final VerificationNotice notice;

    @Inject
    public AgentRunner(QlawkusAgent agent, SoulEngine soulEngine, AgentDeliveryContext delivery, SecretRedactor redactor,
            ReplyLanguageResolver languages, ConversationLifecycle lifecycle, TaskLedgers ledgers, VerificationNotice notice) {
        this.agent = agent;
        this.soulEngine = soulEngine;
        this.delivery = delivery;
        this.redactor = redactor;
        this.languages = languages;
        this.lifecycle = lifecycle;
        this.ledgers = ledgers;
        this.notice = notice;
    }

    public String chat(String memoryId, String message) {
        return reply(memoryId, message).text();
    }

    /** Runs a turn like {@link #chat} and also says which turn it was, so the reply can be marked later. */
    public TurnReply reply(String memoryId, String message) {
        AgentReplyStyle style = ConversationId.isCrew(memoryId)
                ? AgentReplyStyle.DEFAULT
                : languages.resolve(memoryId, message, AgentReplyStyle.DEFAULT);
        AgentTurn turn = AgentTurn.open(memoryId, AgentTurn.channelOf(memoryId, delivery), false, style).request(message);
        ledgers.turnStarted(memoryId, message);
        notice.begin(memoryId);
        FailureSummary failure = null;
        try (AgentTurn.Binding ignored = turn.bind()) {
            String soul = soulEngine.getSystemMessage(memoryId).orElse("");
            return new TurnReply(notice.append(memoryId, agent.chat(memoryId, soul, message)), turn.id());
        } catch (RuntimeException e) {
            failure = FailureSummary.of(e, redactor::redact);
            if (!ConversationId.isCrew(memoryId) && !refusedWithNobodyWaiting(e)) {
                Optional<String> reply = ModelProblems.ownerReply(memoryId, e);
                if (reply.isPresent()) {
                    return TurnReply.notice(notice.append(memoryId, reply.get()));
                }
            }
            throw e;
        } catch (Error e) {
            failure = FailureSummary.of(e, redactor::redact);
            throw e;
        } finally {
            String outcome = failure == null ? "ok" : "error";
            turn.close(outcome, failure);
            ledgers.turnFinished(memoryId, outcome);
            lifecycle.afterTurn(memoryId);
        }
    }

    /** A refusal for the spending limit is an answer to the owner, and a run that did not happen for anything else. */
    private boolean refusedWithNobodyWaiting(RuntimeException failure) {
        return delivery.unattended() && SpendLimitReachedException.in(failure).isPresent();
    }
}
