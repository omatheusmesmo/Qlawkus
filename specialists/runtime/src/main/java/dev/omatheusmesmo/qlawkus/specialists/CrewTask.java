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
        @Description("Everything the worker needs: the goal, the source to use and the shape of the result, up to "
                + "2000 characters, without credentials. The worker sees nothing else of this conversation.")
        String brief,
        @Description("The most the worker may do, within what the owner allows: read (the default), write (also "
                + "create and update) or execute (also run commands). Sending or deleting always waits for the owner.")
        String access,
        @Description("Optional names of the only tools the worker may use. Leave out for all the access covers.")
        List<String> tools,
        @Description("Leave out, for the default model chain. Name a tier (fallback, primary or secondary) only when "
                + "the owner asked for it: a smaller tier fails on long pages or many tools.")
        String model,
        @Description("Optional names of the tasks in this crew that must finish before this one starts.")
        @JsonProperty(required = false)
        List<String> after,
        @Description("When true, this task is cancelled if any task in after did not succeed. Default false.")
        @JsonProperty(required = false)
        @JsonAlias("requires-success")
        boolean requiresSuccess,
        @Description("Optional parts of the owner's memory this worker may see, only when the task cannot be done "
                + "without them: profile, facts (searchMemories) or transcripts (searchTranscripts).")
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
