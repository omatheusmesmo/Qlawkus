package dev.omatheusmesmo.qlawkus.specialists;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.langchain4j.model.output.structured.Description;
import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.List;

/**
 * One task of a crew as the model asks for it. The brief is everything its worker is given. The model is a tier
 * the owner permits, and {@code null} means the default chain. {@code after} names earlier tasks in the same crew
 * that must finish before this task starts. {@code memory} names the slices of the owner's memory the worker may
 * see; without it the worker sees none.
 */
@RegisterForReflection
public record CrewTask(
        @Description("Unique short name: a lowercase letter, then up to 31 lowercase letters, digits or hyphens.")
        String name,
        @Description("Everything the worker needs to know, up to 2000 characters, excluding credentials: the "
                + "goal, the source to use and the shape of the result. The worker sees nothing else of this "
                + "conversation.")
        String brief,
        @Description("The most the worker may do: read (the default), write (also create and update) or execute "
                + "(also run commands). It can only narrow what the owner already allows, and sending or "
                + "deleting is never granted: that always waits for the owner.")
        String access,
        @Description("Optional names of the only tools the worker may use. Leave out to allow every tool "
                + "the access level covers.")
        List<String> tools,
        @Description("Leave out: the worker then runs on the default model chain, which is right for almost every "
                + "task. Name a tier (fallback, primary or secondary, as the owner permits) only when the owner "
                + "asked for that model. A smaller tier has a smaller context window and fails on long pages or "
                + "many tools.")
        String model,
        @Description("Optional names of other tasks in this crew that must finish before this task starts.")
        @JsonProperty(required = false)
        List<String> after,
        @Description("Optional; when true, this task is cancelled without running if any task in after did not "
                + "succeed. Default false.")
        @JsonProperty(required = false)
        @JsonAlias("requires-success")
        boolean requiresSuccess,
        @Description("Optional parts of the owner's memory this worker may see: profile (the owner's profile "
                + "in its instructions), facts (searchMemories) or transcripts (searchTranscripts). Leave out "
                + "unless the task cannot be done without them: by default a worker sees none.")
        @JsonProperty(required = false)
        List<String> memory) {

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
