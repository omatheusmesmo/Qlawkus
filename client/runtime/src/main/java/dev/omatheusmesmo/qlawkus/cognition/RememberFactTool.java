package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Instant;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import io.quarkus.logging.Log;

@ApplicationScoped
public class RememberFactTool {

    static final String REFUSED_TRANSIENT = "Not stored as a fact: it says whether a tool, credential, service or "
            + "build works right now, which can change within the task. Keep it in mind for this task only, and "
            + "remember what is durable about the owner instead.";

    static final String NAME = "rememberFact";

    /** How the answer starts once something the owner said is stored, which the pass after the turn looks for. */
    static final String STORED = "Stored in long-term memory: ";
    static final String STORED_FOR_DAYS = "Stored in long-term memory for a few days: ";

    private final FactStore factStore;
    private final AgentDeliveryContext delivery;
    private final TransientStateGuard transientState;
    private final FactLifetimes lifetimes;
    private final OutsideContent outside;

    @Inject
    public RememberFactTool(FactStore factStore, AgentDeliveryContext delivery, TransientStateGuard transientState,
            FactLifetimes lifetimes, OutsideContent outside) {
        this.factStore = factStore;
        this.delivery = delivery;
        this.transientState = transientState;
        this.lifetimes = lifetimes;
        this.outside = outside;
    }

    @ToolAccess(AccessClass.CREATE)
    @Tool("""
            Save a durable fact about the user to long-term memory. Use it whenever the user asks you to \
            remember something ("lembre-se que...", "remember X", "registra isso", "anota aí") or you learn \
            something about them that will still matter in future conversations (name, GitHub handle, role, \
            preferences, projects). \
            \
            Write a complete declarative statement in third person, so a search finds it later: "User's GitHub \
            handle is octocat", not "octocat"; "User prefers dark mode", not "Always use dark mode". \
            \
            Do NOT store what goes stale within a week: task progress, PR/issue numbers, commit hashes, \
            or whether a tool, login or service is working right now. \
            \
            Pass origin "observed" for something you saw in the environment (a version, a path, \
            a port): it expires after a few days. Leave origin out for anything the user said.""")
    public String rememberFact(@P("The fact to remember, as a complete third-person statement") String fact,
            @P(value = "owner (the user said it, the default) or observed "
                    + "(you saw it in the environment)", required = false) String origin,
            @ToolMemoryId Object memoryId) {
        if (CrewWorkerRefusal.applies(delivery)) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return CrewWorkerRefusal.MESSAGE;
        }
        if (fact == null || fact.isBlank()) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return "Cannot store an empty fact.";
        }
        if (transientState.isTransient(fact)) {
            Log.info("RememberFactTool: refused a statement about transient state");
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return REFUSED_TRANSIENT;
        }
        try {
            Instant now = Instant.now();
            FactOrigin kept = FactOrigin.parse(origin, FactOrigin.OWNER);
            Map<String, Object> metadata = lifetimes.stamp(Map.of(
                    "source", MemorySource.REMEMBER_TOOL.value(),
                    FactStore.STORED_AT, now.toString()), kept, now);
            if (outside.sinceTheOwnerWrote(memoryId).isPresent()) {
                metadata.put(FactOrigin.KEY, FactOrigin.EXTERNAL.value());
            }
            factStore.store(fact, metadata);
            Log.info("RememberFactTool: stored a fact");
            Log.debugf("RememberFactTool: stored fact='%s'", fact);
            return (kept == FactOrigin.OBSERVED ? STORED_FOR_DAYS : STORED) + fact;
        } catch (Exception e) {
            Log.errorf(e, "RememberFactTool: failed to store fact");
            ToolCallOutcome.report(ToolOutcome.ERROR);
            return "Failed to store the fact: " + e.getMessage();
        }
    }
}
