package dev.omatheusmesmo.qlawkus.tools.google.auth;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;

import org.eclipse.microprofile.rest.client.inject.RestClient;

import dev.omatheusmesmo.qlawkus.agent.OAuthCallbackCompletedEvent;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import io.quarkus.logging.Log;

/**
 * Completes a Google authorization: validates the state like the callback always did, exchanges the code
 * (with the PKCE verifier issued next to the state) and stores the result. It is the one place the
 * browser callback, the console's paste field and the chat's paste-back all end up, so the three cannot
 * validate differently.
 *
 * <p>
 * The authorization code is a credential until it is exchanged. Nothing here logs it, puts it in an
 * {@link Outcome} or returns it; the only trace of an attempt is a line with {@code code=present|missing}
 * and {@code state=valid|invalid|unchecked}.
 */
@ApplicationScoped
public class GoogleAuthorizationService {

    private static final int MAX_REPORTED_ERROR = 120;
    private static final String UNKNOWN_CODE = "unknown";
    private static final String CODE_REJECTED_ACTION = "The authorization code expired or was already used: start authorization again.";

    /** How an attempt ended. Everything except {@link #AUTHORIZED} stores nothing. */
    public enum Status {
        AUTHORIZED("Authorized!", 200),
        NOT_AN_ADDRESS("Not an address", 400),
        WRONG_PATH("Wrong address", 400),
        MISSING_CODE_OR_STATE("Bad request", 400),
        GOOGLE_ERROR("Authorization failed", 400),
        INVALID_STATE("Invalid state", 400),
        EXCHANGE_FAILED("Token exchange failed", 400),
        NO_REFRESH_TOKEN("No refresh token", 400),
        FAILED("Unexpected error", 500);

        private final String title;
        private final int httpStatus;

        Status(String title, int httpStatus) {
            this.title = title;
            this.httpStatus = httpStatus;
        }

        public String title() {
            return title;
        }

        public int httpStatus() {
            return httpStatus;
        }
    }

    /** The result of an attempt, with a message that is safe to show the owner (it never holds the code). */
    public record Outcome(Status status, String message) {

        public boolean authorized() {
            return status == Status.AUTHORIZED;
        }

        /** Whether the address is spent: pasting it again cannot work, only a new authorization can. */
        boolean needsNewLink() {
            return switch (status) {
                case INVALID_STATE, EXCHANGE_FAILED, NO_REFRESH_TOKEN -> true;
                case AUTHORIZED, NOT_AN_ADDRESS, WRONG_PATH, MISSING_CODE_OR_STATE, GOOGLE_ERROR, FAILED -> false;
            };
        }
    }

    private final GoogleAuthConfig config;
    private final GoogleDeviceFlowClient oauthClient;
    private final GoogleOAuthStateStore stateStore;
    private final GoogleAuthorizationUrls urls;
    private final Instance<GoogleScopes> googleScopesInstance;
    private final Event<RefreshTokenCapturedEvent> refreshTokenEvent;
    private final Event<OAuthCallbackCompletedEvent> callbackCompletedEvent;
    private final CredentialVaultService vault;

    @Inject
    public GoogleAuthorizationService(GoogleAuthConfig config, @RestClient GoogleDeviceFlowClient oauthClient,
            GoogleOAuthStateStore stateStore, GoogleAuthorizationUrls urls, Instance<GoogleScopes> googleScopesInstance,
            Event<RefreshTokenCapturedEvent> refreshTokenEvent, Event<OAuthCallbackCompletedEvent> callbackCompletedEvent,
            CredentialVaultService vault) {
        this.config = config;
        this.oauthClient = oauthClient;
        this.stateStore = stateStore;
        this.urls = urls;
        this.googleScopesInstance = googleScopesInstance;
        this.refreshTokenEvent = refreshTokenEvent;
        this.callbackCompletedEvent = callbackCompletedEvent;
        this.vault = vault;
    }

    /**
     * Completes the authorization from the address the owner's browser ended on. Only an address whose
     * path is the configured redirect path is accepted; its host is whatever the browser used.
     *
     * @param via where the address came from ({@code console} or {@code chat}), for the log line only
     */
    public Outcome completeFromAddress(String address, String via) {
        var parsed = GoogleCallbackAddress.parse(address);
        if (parsed.isEmpty()) {
            return refused(via, Status.NOT_AN_ADDRESS, false, "unchecked",
                    "Paste the whole address your browser ended on, the one that starts with http.");
        }
        return completeFrom(parsed.get(), via);
    }

    Outcome completeFrom(GoogleCallbackAddress address, String via) {
        String redirectPath = GoogleCallbackAddress.pathOf(config.redirectUri());
        if (!address.isCallbackOf(redirectPath)) {
            return refused(via, Status.WRONG_PATH, address.code() != null, "unchecked",
                    "That address is not the Google callback. It must end on " + redirectPath
                            + ": copy the address of the page your browser showed after you approved access.");
        }
        return complete(address.code(), address.state(), address.error(), address.errorDescription(), via);
    }

    /**
     * Completes the authorization from the parameters Google sent. The state is consumed only once a code
     * and a state are both present, so an incomplete address can be corrected and pasted again.
     */
    public Outcome complete(String code, String state, String error, String errorDescription, String via) {
        boolean codePresent = code != null && !code.isBlank();
        if (error != null) {
            return refused(via, Status.GOOGLE_ERROR, codePresent, "unchecked", errorDetail(error),
                    "Google reported: " + safe(error) + (errorDescription == null ? "" : " - " + safe(errorDescription)));
        }
        if (!codePresent || state == null || state.isBlank()) {
            return refused(via, Status.MISSING_CODE_OR_STATE, codePresent, "unchecked",
                    "The address has no authorization code or no state. Copy the whole address, "
                            + "including everything after the question mark.");
        }
        GoogleOAuthState issued = stateStore.consume(state);
        if (issued == null) {
            return refused(via, Status.INVALID_STATE, true, "invalid", "Start the authorization again.",
                    "The authorization request expired or was already used. Please start the authorization again.");
        }
        return exchange(code, issued, via);
    }

    private Outcome exchange(String code, GoogleOAuthState issued, String via) {
        TokenResponse response;
        try {
            response = oauthClient.exchangeAuthorizationCode(
                    config.requireClientId(),
                    config.requireClientSecret(),
                    code,
                    config.redirectUri(),
                    "authorization_code",
                    issued.codeVerifier);
        } catch (WebApplicationException rejected) {
            return refused(via, Status.EXCHANGE_FAILED, true, "valid",
                    "Google rejected the code (HTTP " + rejected.getResponse().getStatus()
                            + "). Please start the authorization again.");
        } catch (RuntimeException e) {
            Log.errorf("GoogleAuthorization: token exchange failed: %s", explainExchange(e));
            return refused(via, Status.FAILED, true, "valid",
                    "Something went wrong reaching Google. Please try again in a moment.");
        }
        if (response.error() != null) {
            Log.error(codeLine("GoogleAuthorization: token exchange rejected", response.error()));
            return refused(via, Status.EXCHANGE_FAILED, true, "valid",
                    "Google rejected the code: " + safe(response.error()) + ". Please start the authorization again.");
        }
        if (response.refreshToken() == null) {
            urls.requireConsentNextTime();
            return refused(via, Status.NO_REFRESH_TOKEN, true, "valid",
                    "Google did not return a refresh token. Start the authorization again and approve the "
                            + "permissions when asked; if it repeats, remove this app under your Google account's "
                            + "third-party access first.");
        }
        String grantedScopes = resolveGrantedScopes(response, issued);
        refreshTokenEvent.fireAsync(new RefreshTokenCapturedEvent(response.refreshToken(), grantedScopes));
        boolean resuming = issued.memoryId != null;
        if (resuming) {
            callbackCompletedEvent.fireAsync(new OAuthCallbackCompletedEvent(
                    response.refreshToken(), issued.memoryId, issued.providerId, issued.chatId));
        }
        Log.infof("GoogleAuthorization: via=%s code=present state=valid outcome=%s resuming=%s",
                via, Status.AUTHORIZED, resuming);
        boolean toldToChat = resuming && issued.providerId != null && issued.chatId != null;
        return new Outcome(Status.AUTHORIZED,
                authorizedMessage(toldToChat, vault.persistent(), vault.howToPersist()));
    }

    /**
     * The owner's confirmation. A credential that only the memory holds is said so, with the aliases that keep
     * it; a kept one gets the unchanged text.
     */
    static String authorizedMessage(boolean toldToChat, boolean persistent, String howToPersist) {
        String confirmation = toldToChat
                ? "Google is authorized. I am picking up your earlier request."
                : "Google is authorized.";
        if (persistent) {
            return confirmation;
        }
        return confirmation + " It is kept in memory only and will be lost at the next restart. To keep it: "
                + howToPersist;
    }

    private String resolveGrantedScopes(TokenResponse response, GoogleOAuthState issued) {
        if (response.scope() != null && !response.scope().isBlank()) {
            GoogleScopes scopes = googleScopesInstance != null && !googleScopesInstance.isUnsatisfied()
                    ? googleScopesInstance.get()
                    : GoogleScopes.baseOnly();
            String filtered = scopes.filterToPresentModules(response.scope());
            if (!filtered.isBlank()) {
                return filtered;
            }
        }
        if (issued.requestedScopes != null && !issued.requestedScopes.isBlank()) {
            return issued.requestedScopes;
        }
        return urls.requestedScopes();
    }

    private static Outcome refused(String via, Status status, boolean codePresent, String stateCheck, String message) {
        return refused(via, status, codePresent, stateCheck, "", message);
    }

    /** {@code detail} is a provider error code and its action, or empty; never a description or the code. */
    private static Outcome refused(String via, Status status, boolean codePresent, String stateCheck, String detail,
            String message) {
        String line = String.format("GoogleAuthorization: via=%s code=%s state=%s outcome=%s.", via,
                codePresent ? "present" : "missing", stateCheck, status);
        Log.warn(detail.isEmpty() ? line : line + " " + detail);
        return new Outcome(status, message);
    }

    private static String errorDetail(String rawCode) {
        String code = Problems.safeCode(rawCode);
        String action = callbackAction(code);
        String cause = "error=" + (code.isEmpty() ? UNKNOWN_CODE : code) + ".";
        return action.isEmpty() ? cause : cause + " " + action;
    }

    private static String codeLine(String prefix, String rawCode) {
        String code = Problems.safeCode(rawCode);
        String action = callbackAction(code);
        String cause = prefix + " error=" + (code.isEmpty() ? UNKNOWN_CODE : code) + ".";
        return action.isEmpty() ? cause : cause + " " + action;
    }

    private static String explainExchange(Exception failure) {
        String cause = Problems.describe(failure) + ".";
        String action = callbackAction(Problems.code(failure));
        return action.isEmpty() ? cause : cause + " " + action;
    }

    /** Here {@code invalid_grant} is about the authorization code, not a refresh token. */
    private static String callbackAction(String code) {
        return "invalid_grant".equals(code) ? CODE_REJECTED_ACTION : Problems.action(code);
    }

    private static String safe(String value) {
        String cleaned = value.replaceAll("[^A-Za-z0-9_ .:,-]", "?");
        return cleaned.length() > MAX_REPORTED_ERROR ? cleaned.substring(0, MAX_REPORTED_ERROR) : cleaned;
    }
}
