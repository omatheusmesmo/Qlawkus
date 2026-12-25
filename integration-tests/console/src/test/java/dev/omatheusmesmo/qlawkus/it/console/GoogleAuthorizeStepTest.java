package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.containsString;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The other half of the Google step: once the deployment supplies an OAuth client, the wizard offers
 * the authorize link. The link is the entire coupling to the Google module - this module bakes
 * {@code google-workspace} in its manifest without depending on the extension, so the console emits
 * the URL and the endpoint behind it exists only where the capability is really compiled in.
 */
@QuarkusTest
@TestProfile(GoogleAuthorizeStepTest.ConfiguredOAuthClient.class)
class GoogleAuthorizeStepTest {

    public static class ConfiguredOAuthClient implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.google.auth.client-id", "an-oauth-client-id",
                    "qlawkus.google.auth.client-secret", "an-oauth-client-secret");
        }
    }

    @Test
    void googleStep_offersTheAuthorizationLinkOnceTheClientIsConfigured() {
        ConsoleAuth.session()
                .when().get("/console/setup")
                .then().statusCode(200)
                .body(containsString("href=\"/api/google/oauth/start\""));
    }

    /**
     * The authorize link only completes on a browser that can open the redirect. The paste field is the way
     * out from a phone or another machine: it posts the address the browser ended on to the Google module's
     * endpoint, again with nothing but a URL as the coupling.
     */
    @Test
    void googleStep_offersAFieldToPasteTheAddressTheBrowserEndedOn() {
        ConsoleAuth.session()
                .when().get("/console/setup")
                .then().statusCode(200)
                .body(containsString("hx-post=\"/api/google/oauth/paste\""))
                .body(containsString("name=\"url\""))
                .body(containsString("id=\"google-paste-result\""));
    }
}
