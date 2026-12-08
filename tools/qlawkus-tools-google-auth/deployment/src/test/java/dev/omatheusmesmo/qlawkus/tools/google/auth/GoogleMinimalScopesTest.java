package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * In a build with only {@code google-auth} (no Calendar, Gmail, Drive, Sheets or Storage modules),
 * the requested OAuth scopes must be limited to the OIDC base scopes, and any leftover scopes for
 * non-present modules in configuration overrides must be dropped.
 */
@QuarkusTest
class GoogleMinimalScopesTest {

    @Inject
    GoogleAuthorizationUrls urls;

    @Inject
    GoogleScopes googleScopes;

    @Test
    void buildWithoutWorkspaceModulesRequestsOnlyBaseOidcScopes() {
        ConsentQuery query = new ConsentQuery(urls.issue(null, null, null));
        String scope = query.get("scope");
        Set<String> scopes = Arrays.stream(scope.split("\\s+")).collect(Collectors.toSet());

        assertEquals(Set.of("openid", "email", "profile"), scopes);
        assertFalse(scope.contains("gmail"), scope);
        assertFalse(scope.contains("calendar"), scope);
        assertFalse(scope.contains("drive"), scope);
        assertFalse(scope.contains("spreadsheets"), scope);
        assertFalse(scope.contains("devstorage"), scope);
        assertTrue(scope.contains("openid"), scope);
    }

    @Test
    void resolveDropsLeftoverScopesOfNonPresentModules() {
        String resolved = googleScopes.resolveRequestedScopes(Optional.of(
                "openid email profile https://www.googleapis.com/auth/gmail.readonly "
                        + "https://www.googleapis.com/auth/drive https://www.googleapis.com/auth/calendar"));

        assertEquals("openid email profile", resolved);
    }

    @Test
    void resolveKeepsConfiguredNarrowScopeWhenItsModuleIsPresent() {
        GoogleScopes calendarOnly = new GoogleScopes(
                Set.of("auth", "calendar"),
                List.of("openid", "email", "profile", "https://www.googleapis.com/auth/calendar"));

        String resolved = calendarOnly.resolveRequestedScopes(Optional.of(
                "openid email profile https://www.googleapis.com/auth/calendar.readonly "
                        + "https://www.googleapis.com/auth/gmail.modify"));

        assertEquals("openid email profile https://www.googleapis.com/auth/calendar.readonly", resolved);
    }

    public static class LeftoverScopesProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.google.auth.scopes",
                    "openid email profile https://www.googleapis.com/auth/gmail.modify https://www.googleapis.com/auth/drive");
        }
    }

    @QuarkusTest
    @TestProfile(LeftoverScopesProfile.class)
    static class LeftoverConfiguredScopesDroppedTest {

        @Inject
        GoogleAuthorizationUrls urls;

        @Test
        void authorizationUrlDropsLeftoverNonPresentModuleScopes() {
            ConsentQuery query = new ConsentQuery(urls.issue(null, null, null));
            Set<String> scopes = Arrays.stream(query.get("scope").split("\\s+")).collect(Collectors.toSet());

            assertEquals(Set.of("openid", "email", "profile"), scopes);
        }
    }
}
