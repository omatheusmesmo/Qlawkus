package dev.omatheusmesmo.qlawkus.tools.google.auth;

import dev.omatheusmesmo.qlawkus.logging.Problems;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;

/**
 * Wraps a Google API call with automatic access-token refresh on 401, and a single refresh+retry
 * on 403 (insufficient scope is surfaced if it persists). When refresh cannot recover, the original
 * error propagates so the tool can return the diagnostic and the agent can ask the user to
 * (re)authorize.
 */
@ApplicationScoped
public class GoogleApiExecutor {

    @Inject
    Instance<CredentialVaultService> vaultInstance;

    public <T> T executeWithAuthRetry(GoogleApiCall<T> call) throws Exception {
        try {
            return call.execute();
        } catch (WebApplicationException e) {
            int status = e.getResponse().getStatus();
            if (status == 401 && !vaultInstance.isUnsatisfied()) {
                Log.info("Google API returned 401, forcing token refresh and retrying");
                vaultInstance.get().forceRenewAccessToken();
                return call.execute();
            }
            if (status == 403 && !vaultInstance.isUnsatisfied()) {
                Log.info("Google API returned 403, attempting token refresh before giving up");
                vaultInstance.get().forceRenewAccessToken();
                try {
                    return call.execute();
                } catch (WebApplicationException retryEx) {
                    if (retryEx.getResponse().getStatus() == 403) {
                        logStillForbidden(retryEx);
                    }
                    throw retryEx;
                }
            }
            throw e;
        }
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
