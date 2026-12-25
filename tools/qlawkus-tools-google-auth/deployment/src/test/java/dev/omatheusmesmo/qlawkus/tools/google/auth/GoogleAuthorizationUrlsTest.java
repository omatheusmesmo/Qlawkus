package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * What the consent URL asks Google for: a PKCE S256 challenge on every URL, an explicit offline access
 * request, and {@code prompt=consent} only when it is needed to get a refresh token (none stored, the
 * scopes changed, or the last attempt came back without one).
 */
@QuarkusTest
class GoogleAuthorizationUrlsTest {

    @Inject
    GoogleAuthorizationUrls urls;

    @Inject
    GoogleAuthConfig config;

    @InjectMock
    CredentialVaultService vault;

    private ConsentQuery issue() {
        return new ConsentQuery(urls.issue(null, null, null));
    }

    private void stored(Optional<String> grantedScopes) {
        when(vault.hasUsableRefreshToken()).thenReturn(true);
        when(vault.grantedScopes()).thenReturn(grantedScopes);
    }

    @Test
    void everyUrlCarriesAnS256ChallengeThatIsNeverReused() {
        ConsentQuery first = issue();
        ConsentQuery second = issue();

        assertEquals("S256", first.get("code_challenge_method"));
        assertTrue(first.get("code_challenge").matches("[A-Za-z0-9_-]{43}"), first.get("code_challenge"));
        assertNotEquals(first.get("code_challenge"), second.get("code_challenge"));
    }

    @Test
    void offlineAccessIsAskedForExplicitly() {
        assertEquals("offline", issue().get("access_type"));
    }

    @Test
    void theRedirectUriAndScopesAreTheConfiguredOnes() {
        ConsentQuery query = issue();

        assertEquals(config.redirectUri(), query.get("redirect_uri"));
        assertEquals(urls.requestedScopes(), query.get("scope"));
        assertEquals("code", query.get("response_type"));
    }

    @Test
    void withNoStoredRefreshTokenTheOwnerIsAskedForConsent() {
        when(vault.hasUsableRefreshToken()).thenReturn(false);

        assertEquals("consent", issue().get("prompt"));
    }

    @Test
    void withAStoredRefreshTokenForTheSameScopesConsentIsNotForced() {
        List<String> reordered = Arrays.asList(urls.requestedScopes().split(" "));
        Collections.reverse(reordered);
        stored(Optional.of(String.join(" ", reordered)));

        assertFalse(issue().has("prompt"));
    }

    @Test
    void whenTheScopesChangedConsentIsAskedAgain() {
        stored(Optional.of("openid email"));

        assertEquals("consent", issue().get("prompt"));
    }

    @Test
    void whenTheStoredGrantDoesNotRecordItsScopesConsentIsAskedAgain() {
        stored(Optional.empty());

        assertEquals("consent", issue().get("prompt"));
    }

    @Test
    void afterAnAttemptThatCameBackWithoutARefreshTokenTheNextUrlForcesConsentOnce() {
        stored(Optional.of(urls.requestedScopes()));
        urls.requireConsentNextTime();

        assertEquals("consent", issue().get("prompt"));
        assertFalse(issue().has("prompt"));
    }

    @Test
    void whenReauthorizationIsRequiredConsentIsForced() {
        stored(Optional.of(urls.requestedScopes()));
        when(vault.reauthorizationRequired()).thenReturn(true);

        assertEquals("consent", issue().get("prompt"));
    }

    @Test
    void incrementalUrlIncludesGrantedScopesPkceAndConsentWhenExpanding() {
        stored(Optional.of("openid email"));

        ConsentQuery query = new ConsentQuery(
                urls.issueIncremental(null, null, null, List.of("openid", "profile")));

        assertEquals("true", query.get("include_granted_scopes"));
        assertEquals("S256", query.get("code_challenge_method"));
        assertEquals("offline", query.get("access_type"));
        assertEquals("consent", query.get("prompt"));
    }
}
