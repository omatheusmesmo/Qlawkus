package dev.omatheusmesmo.qlawkus.tools.mcp;

import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import dev.omatheusmesmo.qlawkus.logging.Problems;

/**
 * A connection attempt that failed, with the step it failed at and the type of its root cause. Like
 * {@link McpRegistryException} it carries no remote cause and no remote message, so what an upstream
 * server or an OAuth provider said never reaches a caller; the step and the exception types are all that is kept.
 */
final class McpDiscoveryFailure extends McpRegistryException {

    private final String step;
    private final String detail;
    private final String action;

    private McpDiscoveryFailure(String step, String detail, String action) {
        super("MCP connection failed validation or discovery");
        this.step = step;
        this.detail = detail;
        this.action = action;
    }

    static McpDiscoveryFailure of(String server, McpDiscoveryProgress progress, Throwable failure) {
        Throwable culprit = progress.culprit(failure);
        Throwable root = FailureChain.root(culprit);
        String detail = Problems.describe(culprit);
        if (root != culprit) {
            detail = detail + " caused by " + root.getClass().getSimpleName();
        }
        return new McpDiscoveryFailure(progress.step(), detail, McpProblems.action(server, culprit));
    }

    String step() {
        return step;
    }

    String detail() {
        return detail;
    }

    String action() {
        return action;
    }
}
