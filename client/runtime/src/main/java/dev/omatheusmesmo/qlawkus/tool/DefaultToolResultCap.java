package dev.omatheusmesmo.qlawkus.tool;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Default tool result cap when no extension narrows tool output for the current turn.
 */
@DefaultBean
@ApplicationScoped
public class DefaultToolResultCap implements ToolResultCap {

    @Override
    public int cap(int toolMaxChars) {
        return toolMaxChars;
    }
}
