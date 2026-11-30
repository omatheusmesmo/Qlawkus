package dev.omatheusmesmo.qlawkus.logging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.exception.HttpException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Describes a failure for a WARN or ERROR line: the exception type, the HTTP status when a
 * {@link WebApplicationException} is in the chain, and a provider error code read from an allowlisted
 * field of the response body. Nothing else from the body is ever returned, so a token or user content
 * in the body cannot reach a log line.
 */
public final class Problems {

    private static final int MAX_CHAIN_DEPTH = 5;
    private static final Pattern SAFE_CODE = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String INSUFFICIENT_SCOPE = "insufficient_scope";
    private static final String ACCESS_DENIED = "access_denied";

    private static final String INVALID_GRANT_ACTION =
            "The refresh token was revoked or expired: re-authorize Google.";
    private static final String BAD_CLIENT_ACTION =
            "The Google client id or secret is wrong: check GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET.";
    private static final String CONSENT_DECLINED_ACTION =
            "The owner declined the consent screen; start authorization again.";

    private Problems() {
    }

    /**
     * The exception type, then {@code HTTP <status>} and the safe provider code when the failure carries a
     * {@link WebApplicationException}, for example {@code ClientWebApplicationException, HTTP 400, invalid_grant}.
     */
    public static String describe(Throwable failure) {
        return describe(failure, null, null);
    }

    /**
     * As {@link #describe(Throwable)}, with a status and code the caller read from a platform exception that
     * is not a {@link WebApplicationException}. A status found in the chain wins over the supplied one, and a
     * supplied code is kept only when it matches the allowlist.
     */
    public static String describe(Throwable failure, Integer suppliedStatus, String suppliedCode) {
        StringBuilder line = new StringBuilder(failure.getClass().getSimpleName());
        WebApplicationException web = webFailure(failure);
        Integer status = Optional.ofNullable(httpStatus(failure)).orElse(suppliedStatus);
        String code = web != null ? providerCode(web) : safeCode(suppliedCode);
        if (status != null) {
            line.append(", HTTP ").append(status);
        }
        if (!code.isEmpty()) {
            line.append(", ").append(code);
        }
        return line.toString();
    }

    /**
     * The HTTP status of the failure: a {@link WebApplicationException} response, or the status of a model
     * provider's {@link HttpException}, found anywhere in the cause chain. Null when neither is present.
     */
    public static Integer httpStatus(Throwable failure) {
        WebApplicationException web = webFailure(failure);
        if (web != null) {
            return web.getResponse().getStatus();
        }
        return FailureChain.first(failure, HttpException.class).map(HttpException::statusCode).orElse(null);
    }

    /** True when the cause chain shows the host refused the connection or the name does not resolve. */
    public static boolean unreachable(Throwable failure) {
        return FailureChain.first(failure, ConnectException.class).isPresent()
                || FailureChain.first(failure, UnknownHostException.class).isPresent();
    }

    /** The safe provider error code of the failure's response body, or an empty string when there is none. */
    public static String code(Throwable failure) {
        WebApplicationException web = webFailure(failure);
        return web == null ? "" : providerCode(web);
    }

    /** The guidance for a known provider error code, or an empty string for any other code. */
    public static String action(String code) {
        if (code == null) {
            return "";
        }
        return switch (code) {
            case "invalid_grant" -> INVALID_GRANT_ACTION;
            case "invalid_client", "unauthorized_client" -> BAD_CLIENT_ACTION;
            case ACCESS_DENIED -> CONSENT_DECLINED_ACTION;
            default -> "";
        };
    }

    /** The {@link #describe(Throwable)} line followed by the {@link #action(String)} for its code. */
    public static String explain(Throwable failure) {
        String action = action(code(failure));
        String description = describe(failure) + ".";
        return action.isEmpty() ? description : description + " " + action;
    }

    /**
     * True when the 403 says the token lacks the scope: the OAuth code is exactly {@code insufficient_scope},
     * or the body carries Google's {@code ACCESS_TOKEN_SCOPE_INSUFFICIENT} or {@code insufficientPermissions}
     * reason. A 403 without one of those markers is never reported as one.
     */
    public static boolean insufficientScope(Throwable failure) {
        WebApplicationException web = webFailure(failure);
        if (web == null) {
            return false;
        }
        if (INSUFFICIENT_SCOPE.equals(providerCode(web))) {
            return true;
        }
        return hasScopeReason(body(web.getResponse()));
    }

    /**
     * Reads Google's two places for a scope reason: {@code error.details[].reason} (current APIs) and
     * {@code error.errors[].reason} (older ones). Only the reason field counts, so a message that merely
     * mentions a marker is not mistaken for one.
     */
    private static boolean hasScopeReason(String body) {
        if (body.isBlank()) {
            return false;
        }
        try {
            JsonNode error = MAPPER.readTree(body).path("error");
            return hasReason(error.path("details"), "ACCESS_TOKEN_SCOPE_INSUFFICIENT")
                    || hasReason(error.path("errors"), "insufficientPermissions");
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
    }

    private static boolean hasReason(JsonNode entries, String reason) {
        if (!entries.isArray()) {
            return false;
        }
        for (JsonNode entry : entries) {
            if (reason.equals(entry.path("reason").asText(null))) {
                return true;
            }
        }
        return false;
    }

    /** The value as a provider code when it is a safe one, otherwise an empty string. */
    public static String safeCode(String raw) {
        return raw != null && SAFE_CODE.matcher(raw).matches() ? raw : "";
    }

    private static WebApplicationException webFailure(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CHAIN_DEPTH && seen.add(current); depth++) {
            if (current instanceof WebApplicationException web) {
                return web;
            }
            current = current.getCause();
        }
        return null;
    }

    private static String providerCode(WebApplicationException web) {
        return safeCode(codeFrom(body(web.getResponse())));
    }

    /**
     * The provider code in a JSON error body. For an error object the textual {@code status} (such as
     * {@code PERMISSION_DENIED}) wins over the numeric {@code code}, which only repeats the HTTP status
     * already in the line.
     */
    private static String codeFrom(String body) {
        if (body.isBlank()) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(body);
            JsonNode error = root.get("error");
            if (error == null) {
                return null;
            }
            if (error.isTextual()) {
                return error.asText();
            }
            if (error.isObject()) {
                JsonNode status = error.get("status");
                if (status != null && status.isTextual()) {
                    return status.asText();
                }
                JsonNode code = error.get("code");
                if (code != null && (code.isTextual() || code.isNumber())) {
                    return code.asText();
                }
            }
            return null;
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    private static String body(Response response) {
        try {
            if (response.getEntity() instanceof String text) {
                return text;
            }
        } catch (RuntimeException notBuffered) {
            return "";
        }
        try {
            if (!response.hasEntity() || !response.bufferEntity()) {
                return "";
            }
            String text = response.readEntity(String.class);
            return text == null ? "" : text;
        } catch (RuntimeException unreadable) {
            return "";
        }
    }
}
