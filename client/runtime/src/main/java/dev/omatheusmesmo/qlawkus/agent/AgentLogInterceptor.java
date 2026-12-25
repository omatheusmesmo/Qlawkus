package dev.omatheusmesmo.qlawkus.agent;

import java.util.Set;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;

import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Multi;

/**
 * Opens an {@link AgentTurn} around the two {@link AgentService} entry points that take a conversation
 * id and answer in one go or as text: {@code chatSync} and {@code chat}. {@code chatEvents} is not here
 * because {@link AgentStream} already wraps it with the richer stream seam. A {@code chat} turn closes
 * when its text stream terminates, not when the method returns.
 */
@Logged
@Interceptor
@Priority(Interceptor.Priority.APPLICATION)
class AgentLogInterceptor {

    private static final Set<String> TURN_METHODS = Set.of("chatSync", "chat", "chatEvents");

    private final AgentDeliveryContext delivery;
    private final SecretRedactor redactor;
    private final ReplyLanguageResolver languages;
    private final TaskLedgers ledgers;

    @Inject
    public AgentLogInterceptor(AgentDeliveryContext delivery, SecretRedactor redactor, ReplyLanguageResolver languages,
            TaskLedgers ledgers) {
        this.delivery = delivery;
        this.redactor = redactor;
        this.languages = languages;
        this.ledgers = ledgers;
    }

    @AroundInvoke
    Object logInvocation(InvocationContext context) throws Exception {
        if (!TURN_METHODS.contains(context.getMethod().getName())) {
            return context.proceed();
        }
        if (AgentTurn.current() != null)
            return context.proceed();
        String conversation = (String) context.getParameters()[0];
        String message = (String) context.getParameters()[1];
        boolean streamed = !"chatSync".equals(context.getMethod().getName());
        AgentReplyStyle style = languages.resolve(conversation, message, AgentReplyStyle.DEFAULT);
        AgentTurn turn = AgentTurn.open(conversation, AgentTurn.channelOf(conversation, delivery), streamed, style)
                .request(message);
        ledgers.turnStarted(conversation, message);
        Object result;
        try (AgentTurn.Binding ignored = turn.bind()) {
            result = context.proceed();
        } catch (Exception e) {
            turn.close("error", FailureSummary.of(e, redactor::redact));
            ledgers.turnFinished(conversation, "error");
            Log.errorf(e, "Agent turn failed");
            throw e;
        }
        if (result instanceof Multi<?> text) {
            return text.onTermination().invoke((failure, cancelled) -> {
                String outcome = AgentTurn.outcomeOf(failure, cancelled);
                turn.close(outcome, failure == null ? null : FailureSummary.of(failure, redactor::redact));
                ledgers.turnFinished(conversation, outcome);
            });
        }
        turn.close("ok");
        ledgers.turnFinished(conversation, "ok");
        return result;
    }
}
