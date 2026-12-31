package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.List;

import jakarta.ws.rs.WebApplicationException;

import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;

/**
 * Translates HTTP exceptions from Google API REST clients into actionable messages for the agent.
 * Differentiates auth issues (401/403) from request format issues (400) so the LLM doesn't loop
 * into authorization tools when the actual problem is a malformed request.
 */
public final class GoogleApiDiagnostics {

    private GoogleApiDiagnostics() {
    }

    public static String diagnose(String operation, Exception e) {
        ToolCallOutcome.report(ToolOutcome.ERROR);
        if (e instanceof GoogleNotConnectedException notConnected) {
            return notConnected.getOwnerMessage();
        }
        if (e instanceof GoogleInsufficientScopeException insufficient) {
            return insufficient.formatForOperation(operation);
        }
        if (e instanceof WebApplicationException webEx) {
            int status = webEx.getResponse().getStatus();
            boolean insufficientScope = Problems.insufficientScope(webEx);
            List<String> extractedScopes = insufficientScope
                    ? GoogleApiExecutor.extractScopesFromResponse(webEx.getResponse())
                    : List.of();
            String body;
            try {
                body = webEx.getResponse().readEntity(String.class);
            } catch (Exception readEx) {
                body = "";
            }

            return switch (status) {
                case 401 -> "Authorization error while trying to " + operation
                        + " (HTTP 401). The Google access token is missing or expired. "
                        + "Call `startGoogleAuthorization` to re-authorize, then retry. "
                        + GoogleAuthorizationUrls.NEVER_REPEAT;
                case 403 -> insufficientScope
                        ? new GoogleInsufficientScopeException(extractedScopes, null, webEx).formatForOperation(operation)
                        : "Access forbidden while trying to " + operation + " (HTTP 403). "
                                + "The resource may not exist or you lack access. Body: " + body;
                case 400 -> "Bad request while trying to " + operation + ": " + body
                        + "\n\nThis is NOT an authorization problem. The request itself is malformed. "
                        + "Do not call any authorization tool. This is likely a bug; report to the operator.";
                case 404 -> "Not found while trying to " + operation + ": " + body
                        + "\n\nThe target resource does not exist or is not accessible to this account.";
                case 429 -> "Google rate-limited the request (HTTP 429). Wait a few seconds and retry.";
                default -> status >= 500
                        ? "Google API is temporarily unavailable (HTTP " + status + "). Try again in a moment."
                        : "Unexpected HTTP " + status + " while trying to " + operation + ": " + body;
            };
        }
        return "Unexpected error while trying to " + operation + ": "
                + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
    }
}
