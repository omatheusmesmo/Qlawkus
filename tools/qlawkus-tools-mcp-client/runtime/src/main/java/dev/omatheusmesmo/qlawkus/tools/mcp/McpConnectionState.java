package dev.omatheusmesmo.qlawkus.tools.mcp;

/** Connection status without remote diagnostic payloads. */
public enum McpConnectionState {
    READY,
    DISABLED,
    AUTH_REQUIRED,
    UNAVAILABLE
}
