package dev.omatheusmesmo.qlawkus.it.google;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthorizationUrls;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * Verifies that a build with only Calendar and Gmail enabled requests only OIDC, Calendar, and
 * Gmail scopes and omits Drive, Sheets, and Storage scopes.
 */
@QuarkusTest
@TestProfile(CalendarAndGmailOnlyProfile.class)
class GoogleModuleScopesTest {

    @Inject
    GoogleAuthorizationUrls urls;

    @Test
    void buildWithCalendarAndGmailOnlyExcludesOtherModuleScopes() {
        String url = urls.issue(null, null, null);
        String scope = queryParam(url, "scope");
        Set<String> scopes = Arrays.stream(scope.split("\\s+")).collect(Collectors.toSet());

        assertEquals(Set.of(
                "openid",
                "email",
                "profile",
                "https://www.googleapis.com/auth/calendar",
                "https://www.googleapis.com/auth/gmail.modify",
                "https://www.googleapis.com/auth/gmail.readonly",
                "https://www.googleapis.com/auth/gmail.send"), scopes);
        assertFalse(scope.contains("drive"), scope);
        assertFalse(scope.contains("spreadsheets"), scope);
        assertFalse(scope.contains("devstorage"), scope);
    }

    private static String queryParam(String url, String name) {
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8).equals(name)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return "";
    }
}
