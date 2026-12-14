package dev.omatheusmesmo.qlawkus.tools.mcp;

/**
 * Where a connection attempt had got to when it failed. The transport asks for the OAuth token lazily, inside
 * the initialization request, so a failed token request surfaces as a transport error; this keeps it apart.
 */
final class McpDiscoveryProgress {

    private volatile String step = "endpoint check";
    private volatile Throwable tokenFailure;

    void enter(String next) {
        this.step = next;
    }

    void tokenFailed(Throwable failure) {
        this.tokenFailure = failure;
    }

    String step() {
        return tokenFailure != null ? "token request" : step;
    }

    Throwable culprit(Throwable failure) {
        return tokenFailure != null ? tokenFailure : failure;
    }
}
