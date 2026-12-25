package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.io.IOException;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;

import io.quarkus.logging.Log;

public class GoogleAuthHeadersFilter implements ClientRequestFilter {

    private final Instance<CredentialVaultService> vaultInstance;

    @Inject
    public GoogleAuthHeadersFilter(Instance<CredentialVaultService> vaultInstance) {
        this.vaultInstance = vaultInstance;
    }

    @Override
    public void filter(ClientRequestContext context) throws IOException {
        CredentialVaultService vault = vaultInstance.isUnsatisfied() ? null : vaultInstance.get();
        String token = vault == null ? null : vault.getAccessToken();
        if (token != null) {
            context.getHeaders().putSingle(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            return;
        }
        if (vault != null && vault.hasCredential()) {
            Log.warn("Google request refused before it left the process: a credential is stored but no access "
                    + "token could be obtained. The log line above says why; re-authorize Google if this persists.");
            context.abortWith(Response.status(Response.Status.UNAUTHORIZED).build());
            return;
        }
        Log.warn("Google request refused before it left the process: Google is not connected. Connect it from "
                + "the console or ask the agent to start the Google authorization.");
        context.abortWith(Response.status(Response.Status.UNAUTHORIZED).build());
    }
}
