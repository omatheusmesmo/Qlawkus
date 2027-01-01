package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

import dev.langchain4j.model.output.structured.Description;
import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One task of a crew as the model asks for it. The brief is everything its worker is given. The model is a tier
 * the owner permits, and {@code null} means the default chain. {@code after} names earlier tasks in the same crew
 * that must finish before this task starts. {@code memory} names the slices of the owner's memory the worker may
 * see; without it the worker sees none.
 */
@RegisterForReflection
public record CrewTask(
        @Description("Unique short name: a lowercase letter, then up to 31 lowercase letters, digits or hyphens.") String name,
        @Description("All the worker needs: goal, source and shape of the result, up to 2000 characters, no "
                + "credentials. It sees nothing else of this conversation.") String brief,
        @Description("The most the worker may do, within the owner's limit: read (default), write (create, update) "
                + "or execute (commands). Sending or deleting waits for the owner.") String access,
        @Description("Optional: the only tools the worker may use.") List<String> tools,
        @Description("Leave out for the default model chain. Name fallback, primary or secondary only when the owner asked"
                + ": small tiers fail on long pages or many tools.") String model,
        @Description("Optional tasks of this crew that must finish first.") @JsonProperty(required = false) List<String> after,
        @Description("Cancel this task if one in after did not succeed. Default false.") @JsonProperty(required = false) @JsonAlias("requires-success") boolean requiresSuccess,
        @Description("Owner memory the worker may see, only if the task needs it: profile, facts (searchMemories) "
                + "or transcripts (searchTranscripts).") @JsonProperty(required = false) List<String> memory,
        @Description("Workspace repository folder to give the worker its own git worktree of, to change code.") @JsonProperty(required = false) String worktree,
        @Description("Optional role id from listSpecialists.") @JsonProperty(required = false) String specialist) {

    public CrewTask(String name, String brief, String access, List<String> tools, String model, List<String> after,
            boolean requiresSuccess, List<String> memory, String worktree) {
        this(name, brief, access, tools, model, after, requiresSuccess, memory, worktree, null);
    }

    public CrewTask(String name, String brief, String access, List<String> tools, String model, List<String> after,
            boolean requiresSuccess, List<String> memory) {
        this(name, brief, access, tools, model, after, requiresSuccess, memory, null);
    }

    public CrewTask(String name, String brief, String access, List<String> tools, String model, List<String> after,
            boolean requiresSuccess) {
        this(name, brief, access, tools, model, after, requiresSuccess, null);
    }

    public CrewTask(String name, String brief) {
        this(name, brief, null, null, null, null, false);
    }

    public CrewTask(String name, String brief, String access, List<String> tools) {
        this(name, brief, access, tools, null, null, false);
    }

    public CrewTask(String name, String brief, String access, List<String> tools, String model) {
        this(name, brief, access, tools, model, null, false);
    }

    public CrewTask(String name, String brief, List<String> after) {
        this(name, brief, null, null, null, after, false);
    }

    public CrewTask(String name, String brief, List<String> after, boolean requiresSuccess) {
        this(name, brief, null, null, null, after, requiresSuccess);
    }
}
