package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;

/**
 * Builds the Google consent URL, and is the single place that knows how. Two entry points need it -
 * the {@code startGoogleAuthorization} tool (chat) and {@code /api/google/oauth/start} (browser) -
 * and both must issue a state token bound to the same redirect URI and scopes, or the callback
 * rejects the round trip. Keeping the construction here is what stops the two from drifting.
 *
 * <p>
 * Every URL carries a PKCE S256 challenge (the matching verifier stays in {@link GoogleOAuthStateStore})
 * and asks for offline access explicitly. {@code prompt=consent} is added only when Google would
 * otherwise skip the refresh token: none is stored, re-authorization is required, the stored grant
 * was made for other scopes (or does not record them), or the previous attempt came back without one.
 */
@ApplicationScoped
public class GoogleAuthorizationUrls {

    /** What the owner needs to know about a link, next to every one that is sent to a chat. */
    static final String LINK_LIFETIME = "The link works once and lasts ten minutes. If it is too old, ask me for a new one.";

    /** What the model needs to know: a link it sent earlier is still in the conversation and looks usable. */
    static final String NEVER_REPEAT = "A link already in this conversation no longer works: never repeat one.";

    /** The answer of a turn nobody reads, where a link would be dead before the owner sees it. */
    static final String NO_LINK_UNATTENDED = "No link was made: nobody is reading this turn, and a link lasts ten minutes. "
            + "Tell the owner that Google needs authorization, and that they get a link by asking for one in the chat or in "
            + "the Google step of the console.";

    private static final String AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth";

    private final AtomicBoolean consentRequired = new AtomicBoolean();

    private final GoogleAuthConfig config;
    private final GoogleOAuthStateStore stateStore;
    private final CredentialVaultService vault;
    private final Instance<GoogleScopes> googleScopesInstance;

    @Inject
    public GoogleAuthorizationUrls(GoogleAuthConfig config, GoogleOAuthStateStore stateStore, CredentialVaultService vault,
            Instance<GoogleScopes> googleScopesInstance) {
        this.config = config;
        this.stateStore = stateStore;
        this.vault = vault;
        this.googleScopesInstance = googleScopesInstance;
    }

    /**
     * Whether an OAuth client is configured at all. Callers surface this as a diagnostic rather than
     * sending the user to a URL Google would reject.
     */
    public boolean clientConfigured() {
        return config.clientConfigured();
    }

    /**
     * Makes the next URL ask for consent again. Called when an authorization came back without a refresh
     * token, which Google does for a client the account already approved when consent is not forced.
     */
    public void requireConsentNextTime() {
        consentRequired.set(true);
    }

    /**
     * The space-separated OAuth2 scopes requested by default for the Google modules present in this
     * build, with any non-present module scopes dropped from configuration overrides.
     */
    public String requestedScopes() {
        return scopes().resolveRequestedScopes(config.scopes());
    }

    /**
     * Issues a fresh state token and returns the consent URL to send the user to. The delivery
     * identifiers are carried through the state so the callback can notify the originating chat;
     * pass {@code null} for all three when the flow starts from a browser, where there is no chat to
     * answer and the confirmation is the callback page itself.
     */
    public String issue(String memoryId, String providerId, String chatId) {
        String requested = requestedScopes();
        GoogleOAuthStateStore.IssuedState state = stateStore.issue(memoryId, providerId, chatId, requested);
        boolean consent = needsConsent(requested);
        Log.infof("GoogleAuthorizationUrls: authorization URL generated, redirect_uri=%s memoryId=%s consent=%s",
                config.redirectUri(), memoryId, consent);
        return buildUrl(requested, state, consent, false);
    }

    /**
     * Issues an incremental authorization URL asking for {@code neededScopes} with
     * {@code include_granted_scopes=true} and PKCE, keeping previously granted scopes intact.
     */
    public String issueIncremental(String memoryId, String providerId, String chatId,
            Collection<String> neededScopes) {
        List<String> filteredNeeded = scopes().filterToPresentModules(neededScopes);
        String incrementalScopes = filteredNeeded.isEmpty()
                ? requestedScopes()
                : String.join(" ", filteredNeeded);
        String baseExisting = vault.grantedScopes()
                .map(s -> scopes().filterToPresentModules(s))
                .orElse("");
        List<String> mergedList = GoogleScopes.mergeScopes(
                baseExisting.isBlank() ? String.join(" ", GoogleScopes.BASE_SCOPES) : baseExisting,
                Arrays.asList(incrementalScopes.split("\\s+")));
        String mergedScopes = String.join(" ", mergedList);

        GoogleOAuthStateStore.IssuedState state = stateStore.issue(memoryId, providerId, chatId, mergedScopes);
        boolean consent = needsIncrementalConsent(incrementalScopes);
        Log.infof("GoogleAuthorizationUrls: incremental authorization URL generated, redirect_uri=%s memoryId=%s consent=%s",
                config.redirectUri(), memoryId, consent);
        return buildUrl(incrementalScopes, state, consent, true);
    }

    private String buildUrl(String scope, GoogleOAuthStateStore.IssuedState state, boolean consent,
            boolean includeGrantedScopes) {
        return AUTH_ENDPOINT
                + "?client_id=" + encode(config.requireClientId())
                + "&redirect_uri=" + encode(config.redirectUri())
                + "&response_type=code"
                + "&scope=" + encode(scope)
                + "&access_type=offline"
                + (includeGrantedScopes ? "&include_granted_scopes=true" : "")
                + "&code_challenge=" + encode(state.codeChallenge())
                + "&code_challenge_method=S256"
                + (consent ? "&prompt=consent" : "")
                + "&state=" + encode(state.token());
    }

    private boolean needsConsent(String requested) {
        if (consentRequired.getAndSet(false)) {
            return true;
        }
        if (!vault.hasUsableRefreshToken() || vault.reauthorizationRequired()) {
            return true;
        }
        Optional<String> granted = vault.grantedScopes();
        return granted.isEmpty() || !scopeSet(granted.get()).equals(scopeSet(requested));
    }

    private boolean needsIncrementalConsent(String incrementalScopes) {
        if (consentRequired.getAndSet(false)) {
            return true;
        }
        if (!vault.hasUsableRefreshToken() || vault.reauthorizationRequired()) {
            return true;
        }
        Optional<String> granted = vault.grantedScopes();
        return granted.isEmpty() || !scopeSet(granted.get()).containsAll(scopeSet(incrementalScopes));
    }

    private GoogleScopes scopes() {
        return googleScopesInstance != null && !googleScopesInstance.isUnsatisfied()
                ? googleScopesInstance.get()
                : GoogleScopes.baseOnly();
    }

    private static Set<String> scopeSet(String scopes) {
        return new HashSet<>(Arrays.asList(scopes.trim().split("\\s+")));
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
