package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import io.quarkus.logging.Log;

/**
 * Wraps a Google API call with automatic access-token refresh on 401, and a single refresh+retry
 * on 403 (generating an incremental consent link when {@code insufficient_scope} persists). Without
 * a stored or in-memory credential the call is refused before it reaches Google, with
 * {@link GoogleNotConnectedException}.
 */
@ApplicationScoped
public class GoogleApiExecutor {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern HEADER_SCOPE = Pattern.compile("scope=\"([^\"]+)\"");

    private final Instance<CredentialVaultService> vaultInstance;
    private final Instance<GoogleAuthorizationUrls> authorizationUrlsInstance;
    private final Instance<GoogleAuthDeliveryContext> deliveryContextInstance;
    private final Instance<GoogleScopes> googleScopesInstance;

    @Inject
    public GoogleApiExecutor(Instance<CredentialVaultService> vaultInstance,
            Instance<GoogleAuthorizationUrls> authorizationUrlsInstance,
            Instance<GoogleAuthDeliveryContext> deliveryContextInstance, Instance<GoogleScopes> googleScopesInstance) {
        this.vaultInstance = vaultInstance;
        this.authorizationUrlsInstance = authorizationUrlsInstance;
        this.deliveryContextInstance = deliveryContextInstance;
        this.googleScopesInstance = googleScopesInstance;
    }

    /** Whether an account was connected, so that a Google tool has something to work with. */
    public boolean connected() {
        return vaultInstance.isResolvable() && vaultInstance.get().connected();
    }

    public <T> T executeWithAuthRetry(GoogleApiCall<T> call) throws Exception {
        return executeWithAuthRetry(List.of(), call);
    }

    public <T> T executeWithAuthRetry(Collection<String> requiredScopes, GoogleApiCall<T> call) throws Exception {
        if (vaultInstance.isUnsatisfied()) {
            Log.info(
                    "Google call skipped: this build has no credential vault. Rebuild with qlawkus.google.vault.enabled=true.");
            throw GoogleNotConnectedException.vaultMissing();
        }
        CredentialVaultService vault = vaultInstance.get();
        if (!vault.hasCredential()) {
            if (!vault.persistent()) {
                Log.info("Google call skipped: not connected, and any credential would be kept in memory only (lost "
                        + "at restart). Store the keystore aliases named in the reply to keep it.");
                throw GoogleNotConnectedException.notPersisted(vault.howToPersist());
            }
            Log.info("Google call skipped: not connected (no credential). Authorize Google to enable the Google tools.");
            throw new GoogleNotConnectedException();
        }
        try {
            return call.execute();
        } catch (WebApplicationException e) {
            int status = e.getResponse().getStatus();
            if (status == 401) {
                if (vaultInstance.get().reauthorizationRequired()) {
                    throw e;
                }
                Log.info("Google API returned 401, forcing token refresh and retrying");
                vaultInstance.get().forceRenewAccessToken();
                return call.execute();
            }
            if (status == 403) {
                if (vaultInstance.get().reauthorizationRequired()) {
                    throw e;
                }
                Log.info("Google API returned 403, attempting token refresh before giving up");
                vaultInstance.get().forceRenewAccessToken();
                try {
                    return call.execute();
                } catch (WebApplicationException retryEx) {
                    if (retryEx.getResponse().getStatus() == 403) {
                        logStillForbidden(retryEx);
                        if (Problems.insufficientScope(retryEx)) {
                            throw buildInsufficientScopeException(requiredScopes, retryEx);
                        }
                    }
                    throw retryEx;
                }
            }
            throw e;
        }
    }

    private GoogleInsufficientScopeException buildInsufficientScopeException(
            Collection<String> requiredScopes, WebApplicationException retryEx) {
        List<String> needed = resolveNeededScopes(requiredScopes, retryEx);
        String consentUrl = issueIncrementalUrl(needed);
        return new GoogleInsufficientScopeException(needed, consentUrl, retryEx);
    }

    private List<String> resolveNeededScopes(Collection<String> declaredScopes, WebApplicationException failure) {
        Set<String> collected = new LinkedHashSet<>();
        if (declaredScopes != null) {
            for (String scope : declaredScopes) {
                if (scope != null && !scope.isBlank()) {
                    collected.add(scope.trim());
                }
            }
        }
        collected.addAll(extractScopesFromResponse(failure.getResponse()));
        if (googleScopesInstance != null && !googleScopesInstance.isUnsatisfied()) {
            return googleScopesInstance.get().filterToPresentModules(collected);
        }
        return List.copyOf(collected);
    }

    private String issueIncrementalUrl(List<String> neededScopes) {
        if (authorizationUrlsInstance == null || authorizationUrlsInstance.isUnsatisfied()) {
            return null;
        }
        GoogleAuthorizationUrls urls = authorizationUrlsInstance.get();
        if (!urls.clientConfigured()) {
            return null;
        }
        String memoryId = null;
        String providerId = null;
        String chatId = null;
        if (deliveryContextInstance != null && !deliveryContextInstance.isUnsatisfied()) {
            GoogleAuthDeliveryContext ctx = deliveryContextInstance.get();
            if (ctx.hasDeliveryInfo()) {
                memoryId = ConversationId.isUnattended(ctx.memoryId()) ? null : ctx.memoryId();
                providerId = ctx.providerId();
                chatId = ctx.chatId();
            }
        }
        return urls.issueIncremental(memoryId, providerId, chatId, neededScopes);
    }

    static List<String> extractScopesFromResponse(Response response) {
        if (response == null) {
            return List.of();
        }
        Set<String> scopes = new LinkedHashSet<>();
        String authHeader = response.getHeaderString("WWW-Authenticate");
        if (authHeader != null && !authHeader.isBlank()) {
            Matcher matcher = HEADER_SCOPE.matcher(authHeader);
            if (matcher.find()) {
                addSplitScopes(scopes, matcher.group(1));
            }
        }
        String body = readBufferedBody(response);
        if (!body.isBlank()) {
            try {
                JsonNode details = MAPPER.readTree(body).path("error").path("details");
                if (details.isArray()) {
                    for (JsonNode detail : details) {
                        JsonNode metadataScope = detail.path("metadata").path("scope");
                        if (metadataScope.isTextual()) {
                            addSplitScopes(scopes, metadataScope.asText());
                        }
                    }
                }
            } catch (Exception e) {
                Log.debugf("Could not parse Google error JSON for scope extraction (%s); falling back to declared scopes",
                        e.getClass().getSimpleName());
            }
        }
        return List.copyOf(scopes);
    }

    private static void addSplitScopes(Set<String> target, String raw) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        Arrays.stream(raw.trim().split("\\s+"))
                .filter(s -> !s.isBlank())
                .forEach(target::add);
    }

    private static String readBufferedBody(Response response) {
        try {
            if (response.getEntity() instanceof String text) {
                return text;
            }
            if (response.hasEntity() && response.bufferEntity()) {
                String text = response.readEntity(String.class);
                return text == null ? "" : text;
            }
        } catch (RuntimeException e) {
            Log.debugf("Could not read buffered Google error body (%s); falling back to declared scopes",
                    e.getClass().getSimpleName());
        }
        return "";
    }

    private static void logStillForbidden(WebApplicationException retryEx) {
        if (Problems.insufficientScope(retryEx)) {
            Log.warnf("Google API still 403 after token refresh, insufficient scope: %s. "
                    + "Re-authorize Google with the required scopes.", Problems.describe(retryEx));
        } else {
            Log.warnf("Google refused the request after a token refresh: %s.", Problems.describe(retryEx));
        }
    }

    @FunctionalInterface
    public interface GoogleApiCall<T> {
        T execute() throws Exception;
    }
}
