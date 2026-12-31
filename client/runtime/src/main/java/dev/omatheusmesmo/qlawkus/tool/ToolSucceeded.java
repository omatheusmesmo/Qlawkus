package dev.omatheusmesmo.qlawkus.tool;

/**
 * Fired after a tool call that did what it was asked, whichever turn made it. A call that failed, was refused or waits for
 * the owner fires nothing, also when the tool said so in its answer and reported it to {@code ToolCallOutcome}.
 *
 * @param tool the name the model sees
 */
public record ToolSucceeded(String tool) {
}
