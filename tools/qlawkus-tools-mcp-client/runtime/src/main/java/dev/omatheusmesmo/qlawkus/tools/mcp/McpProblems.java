package dev.omatheusmesmo.qlawkus.tools.mcp;

import dev.omatheusmesmo.qlawkus.logging.Problems;

/**
 * The cause and the action for an MCP server that failed to connect or to discover its tools. The server is named
 * by its connection id. Only {@link Problems} reads the failure, so a URL, header or credential of the connection
 * never reaches the line.
 */
final class McpProblems {

    private McpProblems() {
    }

    static String explain(String server, Throwable failure) {
        if (failure instanceof McpDiscoveryFailure discovery) {
            String line = "Failed during " + discovery.step() + ": " + discovery.detail() + ".";
            return discovery.action().isEmpty() ? line : line + " " + discovery.action();
        }
        String cause = Problems.describe(failure) + ".";
        String action = action(server, failure);
        return action.isEmpty() ? cause : cause + " " + action;
    }

    static String action(String server, Throwable failure) {
        Integer status = Problems.httpStatus(failure);
        if (status != null && (status == 401 || status == 403)) {
            return "Check the credentials of MCP server " + server + ".";
        }
        if (Problems.unreachable(failure)) {
            return "Check that MCP server " + server + " is running and reachable.";
        }
        return "";
    }
}
