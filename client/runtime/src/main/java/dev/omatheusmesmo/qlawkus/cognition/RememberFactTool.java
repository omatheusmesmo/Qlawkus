package dev.omatheusmesmo.qlawkus.cognition;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Instant;
import java.util.Map;

@ApplicationScoped
public class RememberFactTool {

    static final String REFUSED_TRANSIENT = "Not stored as a fact: it says whether a tool, credential, service or "
            + "build works right now, which can change within the task. Keep it in mind for this task only, and "
            + "remember what is durable about the owner instead.";

    @Inject
    FactStore factStore;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    TransientStateGuard transientState;

    @Inject
    FactLifetimes lifetimes;

    @Tool("""
            Save a fact about the user to long-term memory so it persists across conversations. \
            Use this whenever the user explicitly asks you to remember something ("lembre-se que...", \
            "remember X", "registra isso", "anota aí") OR when you learn an important piece of context \
            about them (their name, GitHub handle, role, preferences, projects, contact info, etc) \
            that would be useful in future conversations. \
            \
            Phrase the fact as a complete statement in third person, e.g. "User's GitHub handle is \
            omatheusmesmo" instead of just "omatheusmesmo". This makes the fact retrievable later via \
            semantic search. \
            \
            Only store durable facts that will still matter later. Do NOT store ephemeral details — \
            task progress, PR/issue numbers, commit hashes, "fixed bug X", whether a tool, login or \
            service is working right now, or anything that goes stale within a week. Write declarative facts ("User prefers dark mode"), not instructions to \
            yourself ("Always use dark mode"). \
            \
            Pass origin "observed" for something you saw in the environment while working (a version, \
            a path, a port) rather than something the user told you: it expires after a few days and is \
            then dropped by the memory review. Leave origin out for anything the user said.""")
    public String rememberFact(@P("The fact to remember, as a complete third-person statement") String fact,
            @P(value = "Where the fact comes from: owner (the user said it, the default) or observed "
                    + "(you saw it in the environment)", required = false) String origin) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        if (fact == null || fact.isBlank()) {
            return "Cannot store an empty fact.";
        }
        if (transientState.isTransient(fact)) {
            Log.info("RememberFactTool: refused a statement about transient state");
            return REFUSED_TRANSIENT;
        }
        try {
            Instant now = Instant.now();
            factStore.store(fact, lifetimes.stamp(Map.of(
                    "source", MemorySource.REMEMBER_TOOL.value(),
                    "stored_at", now.toString()), FactOrigin.parse(origin, FactOrigin.OWNER), now));
            Log.info("RememberFactTool: stored a fact");
            Log.debugf("RememberFactTool: stored fact='%s'", fact);
            return "Stored in long-term memory: " + fact;
        } catch (Exception e) {
            Log.errorf(e, "RememberFactTool: failed to store fact");
            return "Failed to store the fact: " + e.getMessage();
        }
    }
}
