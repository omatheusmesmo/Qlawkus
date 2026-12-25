package dev.omatheusmesmo.qlawkus.tool;

import jakarta.enterprise.context.ApplicationScoped;

import io.quarkus.arc.DefaultBean;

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
