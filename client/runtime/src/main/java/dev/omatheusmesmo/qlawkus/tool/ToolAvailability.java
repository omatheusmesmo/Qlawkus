package dev.omatheusmesmo.qlawkus.tool;

/**
 * Lets an extension withhold its own {@code @QlawTool} tools from the model, for a feature its
 * configuration turns off. It is asked on every turn, so the bean has to answer without doing work.
 */
public interface ToolAvailability {

    /** Whether the tool named {@code toolName} may be offered. Answer {@code true} for tools you do not own. */
    boolean isOffered(String toolName);
}
