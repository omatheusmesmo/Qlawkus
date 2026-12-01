package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.List;

/**
 * Thrown when Google rejects a request with HTTP 403 {@code insufficient_scope} and carries the
 * required scope(s) along with an incremental consent URL when available.
 */
public class GoogleInsufficientScopeException extends RuntimeException {

    private final List<String> requiredScopes;
    private final String consentUrl;

    public GoogleInsufficientScopeException(List<String> requiredScopes, String consentUrl, Throwable cause) {
        super("Google API returned HTTP 403 insufficient_scope", cause);
        this.requiredScopes = requiredScopes == null ? List.of() : List.copyOf(requiredScopes);
        this.consentUrl = consentUrl;
    }

    public List<String> requiredScopes() {
        return requiredScopes;
    }

    public String consentUrl() {
        return consentUrl;
    }

    public String formatForOperation(String operation) {
        StringBuilder message = new StringBuilder("Permission denied while trying to ")
                .append(operation)
                .append(" (HTTP 403 - insufficient scope). The current authorization does not include the required permission.");
        if (!requiredScopes.isEmpty()) {
            message.append(" Needed scope(s): ").append(String.join(" ", requiredScopes)).append(".");
        }
        if (consentUrl != null && !consentUrl.isBlank()) {
            message.append(" Open this incremental authorization link in your browser to grant access:\n\n")
                    .append(consentUrl)
                    .append("\n\nIf the page does not load, copy the address your browser ended on and paste it here in this chat, or into the Google step of the console.");
        } else {
            message.append(" Call `startGoogleAuthorization` to re-authorize with the updated scopes, then retry.");
        }
        return message.toString();
    }
}
