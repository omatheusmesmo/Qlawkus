package dev.omatheusmesmo.qlawkus.tool;

/**
 * A {@code @QlawTool} bean that works only while something is in place, such as a connected account or a
 * configured backend. Until then none of its tools is offered: a definition costs tokens in every request, and
 * a tool that can only refuse buys nothing for them.
 */
public interface ConditionalTool {

    /** Whether the tools of this bean can work now. Asked on every turn, so answer from memory. */
    boolean isUsable();
}
