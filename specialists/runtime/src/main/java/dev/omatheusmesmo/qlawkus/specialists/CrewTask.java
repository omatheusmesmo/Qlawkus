package dev.omatheusmesmo.qlawkus.specialists;

import dev.langchain4j.model.output.structured.Description;
import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.List;

/** One task of a crew as the model asks for it. The brief is everything its worker is given. */
@RegisterForReflection
public record CrewTask(
        @Description("Unique short name: a lowercase letter, then up to 31 lowercase letters, digits or hyphens.")
        String name,
        @Description("Everything the worker needs to know, up to 2000 characters, excluding credentials. "
                + "The worker sees nothing else of this conversation.")
        String brief,
        @Description("The most the worker may do: read (the default), write (also create and update) or execute "
                + "(also run commands). It can only narrow what the owner already allows, and sending or "
                + "deleting is never granted: that always waits for the owner.")
        String access,
        @Description("Optional names of the only tools the worker may use. Leave out to allow every tool "
                + "the access level covers.")
        List<String> tools) {

    public CrewTask(String name, String brief) {
        this(name, brief, null, null);
    }
}
