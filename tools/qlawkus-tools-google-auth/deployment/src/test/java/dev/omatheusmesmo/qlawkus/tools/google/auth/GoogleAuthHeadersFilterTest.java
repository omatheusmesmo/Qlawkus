package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * No request reaches Google without an access token, whether or not a credential is stored: a direct REST
 * client call that bypasses the tools' own check is refused in the process too.
 */
class GoogleAuthHeadersFilterTest {

    @Test
    void aRequestWithNoCredentialAtAllIsRefusedBeforeItLeaves() throws Exception {
        CredentialVaultService vault = mock(CredentialVaultService.class);
        when(vault.getAccessToken()).thenReturn(null);
        when(vault.hasCredential()).thenReturn(false);
        ClientRequestContext context = context();

        filter(vault).filter(context);

        assertRefused(context);
    }

    @Test
    void aRequestWithNoVaultIsRefusedBeforeItLeaves() throws Exception {
        ClientRequestContext context = context();

        filter(null).filter(context);

        assertRefused(context);
    }

    @Test
    void aRequestWithATokenCarriesItAndProceeds() throws Exception {
        CredentialVaultService vault = mock(CredentialVaultService.class);
        when(vault.getAccessToken()).thenReturn("token-value");
        ClientRequestContext context = context();

        filter(vault).filter(context);

        assertEquals("Bearer token-value", context.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        verify(context, never()).abortWith(any());
    }

    private static void assertRefused(ClientRequestContext context) {
        ArgumentCaptor<Response> response = ArgumentCaptor.forClass(Response.class);
        verify(context).abortWith(response.capture());
        assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), response.getValue().getStatus());
        assertFalse(context.getHeaders().containsKey(HttpHeaders.AUTHORIZATION));
    }

    @SuppressWarnings("unchecked")
    private static GoogleAuthHeadersFilter filter(CredentialVaultService vault) {
        Instance<CredentialVaultService> instance = mock(Instance.class);
        when(instance.isUnsatisfied()).thenReturn(vault == null);
        when(instance.get()).thenReturn(vault);
        GoogleAuthHeadersFilter filter = new GoogleAuthHeadersFilter();
        filter.vaultInstance = instance;
        return filter;
    }

    private static ClientRequestContext context() {
        ClientRequestContext context = mock(ClientRequestContext.class);
        MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();
        when(context.getHeaders()).thenReturn(headers);
        return context;
    }
}
