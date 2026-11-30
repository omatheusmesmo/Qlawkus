package dev.omatheusmesmo.qlawkus.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import org.junit.jupiter.api.Test;

class ProblemsTest {

    @Test
    void anOAuthErrorCodeFromTheBodyIsNamedWithTheStatus() {
        WebApplicationException failure = tokenFailure(400,
                "{\"error\":\"invalid_grant\",\"error_description\":\"Token has been expired or revoked.\"}");

        assertEquals("WebApplicationException, HTTP 400, invalid_grant", Problems.describe(failure));
    }

    @Test
    void aTokenInAnotherFieldOfTheBodyNeverAppears() {
        WebApplicationException failure = tokenFailure(403,
                "{\"error\":{\"code\":403,\"status\":\"PERMISSION_DENIED\",\"message\":\"secret ya29.TOKEN\"}}");

        String line = Problems.describe(failure);

        assertEquals("WebApplicationException, HTTP 403, PERMISSION_DENIED", line);
        assertFalse(line.contains("ya29"), line);
    }

    @Test
    void aCodeWithCharactersOutsideTheAllowlistIsDropped() {
        WebApplicationException failure = tokenFailure(400, "{\"error\":\"ya29 has spaces!\"}");

        assertEquals("WebApplicationException, HTTP 400", Problems.describe(failure));
    }

    @Test
    void aNumericErrorCodeIsReadWhenThereIsNoStatus() {
        WebApplicationException failure = tokenFailure(429, "{\"error\":{\"code\":429}}");

        assertEquals("WebApplicationException, HTTP 429, 429", Problems.describe(failure));
    }

    @Test
    void aNonJsonBodyYieldsNoCode() {
        WebApplicationException failure = tokenFailure(502, "<html>Bad gateway</html>");

        assertEquals("WebApplicationException, HTTP 502", Problems.describe(failure));
    }

    @Test
    void aWrappedWebApplicationExceptionStillReportsItsStatus() {
        Throwable failure = new IllegalStateException(tokenFailure(503, "{\"error\":\"temporarily_unavailable\"}"));

        assertEquals("IllegalStateException, HTTP 503, temporarily_unavailable", Problems.describe(failure));
    }

    @Test
    void aPlainFailureNamesOnlyItsType() {
        assertEquals("IOException", Problems.describe(new IOException("connection reset by peer")));
    }

    @Test
    void theRevokedRefreshTokenCodeAsksForReauthorization() {
        String action = Problems.action("invalid_grant");

        assertTrue(action.contains("re-authorize"), action);
    }

    @Test
    void aBadClientCodeNamesTheConfigurationKeys() {
        String action = Problems.action("invalid_client");

        assertTrue(action.contains("GOOGLE_CLIENT_ID"), action);
        assertEquals(action, Problems.action("unauthorized_client"));
    }

    @Test
    void anUnknownCodeHasNoAction() {
        assertEquals("", Problems.action("server_error"));
        assertEquals("", Problems.action(null));
    }

    @Test
    void theExplanationJoinsTheCauseAndTheAction() {
        WebApplicationException failure = tokenFailure(400, "{\"error\":\"invalid_grant\"}");

        assertEquals("WebApplicationException, HTTP 400, invalid_grant. "
                + "The refresh token was revoked or expired: re-authorize Google.", Problems.explain(failure));
    }

    @Test
    void theExplanationOfAnUnknownCodeEndsWithTheCause() {
        assertEquals("IOException.", Problems.explain(new IOException("reset")));
    }

    @Test
    void anInsufficientScopeIsOnlyClaimedWhenTheBodySaysSo() {
        WebApplicationException scope = tokenFailure(403,
                "{\"error\":{\"status\":\"PERMISSION_DENIED\",\"details\":[{\"reason\":\"ACCESS_TOKEN_SCOPE_INSUFFICIENT\"}]}}");
        WebApplicationException plain = tokenFailure(403, "{\"error\":{\"status\":\"PERMISSION_DENIED\"}}");

        assertTrue(Problems.insufficientScope(scope));
        assertFalse(Problems.insufficientScope(plain));
    }

    @Test
    void aScopeMarkerOnlyCountsAsTheReasonFieldNeverInsideAMessage() {
        WebApplicationException legacy = tokenFailure(403,
                "{\"error\":{\"code\":403,\"errors\":[{\"reason\":\"insufficientPermissions\"}]}}");
        WebApplicationException mentioned = tokenFailure(403,
                "{\"error\":{\"status\":\"PERMISSION_DENIED\",\"message\":\"not ACCESS_TOKEN_SCOPE_INSUFFICIENT, nor insufficientPermissions\"}}");

        assertTrue(Problems.insufficientScope(legacy));
        assertFalse(Problems.insufficientScope(mentioned));
    }

    @Test
    void anInsufficientScopeIsClaimedForTheExactOauthCodeOnly() {
        assertTrue(Problems.insufficientScope(tokenFailure(403, "{\"error\":\"insufficient_scope\"}")));
        assertFalse(Problems.insufficientScope(tokenFailure(403, "{\"error\":\"insufficient_quota\"}")));
    }

    @Test
    void theSafeCodeRejectsAnythingOutsideTheAllowlist() {
        assertEquals("invalid_grant", Problems.safeCode("invalid_grant"));
        assertEquals("", Problems.safeCode("bad code"));
        assertEquals("", Problems.safeCode(null));
    }

    private static WebApplicationException tokenFailure(int status, String body) {
        return new WebApplicationException(Response.status(status).entity(body).build());
    }
}
