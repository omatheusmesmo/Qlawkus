package dev.omatheusmesmo.qlawkus.tool;

import java.util.Locale;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;

/**
 * Opens a {@link Toolkit}. It only answers: {@link Toolkits} reads the answer from the conversation, and
 * {@link QlawToolProvider} adds the names of the toolkits to the description.
 */
@QlawTool
@ApplicationScoped
public class OpenToolkitTool implements ConditionalTool {

    static final String NAME = "openToolkit";
    static final String OPENED = "Opened toolkit: ";

    private final Toolkits toolkits;

    @Inject
    OpenToolkitTool(Toolkits toolkits) {
        this.toolkits = toolkits;
    }

    @Override
    public boolean isUsable() {
        return toolkits.enabled();
    }

    @ToolAccess(AccessClass.READ)
    @Tool("Get more tools, for what the tools you have cannot do. They are ready in your next step. Open a toolkit "
            + "before you say that something cannot be done.")
    public String openToolkit(@P("The name of the toolkit.") String toolkit) {
        String name = toolkit == null ? "" : toolkit.strip().toLowerCase(Locale.ROOT);
        return toolkits.names().contains(name) ? OPENED + name
                : "No such toolkit. Use one of: " + String.join(", ", toolkits.names()) + ".";
    }
}
