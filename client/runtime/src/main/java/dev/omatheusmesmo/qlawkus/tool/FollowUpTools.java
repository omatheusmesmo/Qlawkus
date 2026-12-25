package dev.omatheusmesmo.qlawkus.tool;

import java.util.Set;

/**
 * A {@code @QlawTool} bean with tools that only act on something that is already there: the status of a job, the
 * input of an open terminal. They are offered once there is something to act on, from the next round of the turn
 * that made it, because a definition costs tokens in every request. The tool that makes the thing stays, and so does
 * a tool that lists what there is, so the model can still tell the owner that there is nothing. A conversation that
 * has used a tool of the bean keeps them all.
 */
public interface FollowUpTools {

    /** The names of the tools of this bean that need something to act on. */
    Set<String> followUps();

    /**
     * Whether {@code toolName}, one of {@link #followUps()}, has something to act on in {@code conversation}. Asked
     * on every round of every turn, so answer without parsing files or calling another service.
     */
    boolean hasSubject(String toolName, String conversation);
}
