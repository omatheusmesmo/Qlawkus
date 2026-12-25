package dev.omatheusmesmo.qlawkus.messaging.slack;

import java.util.Map;

import io.quarkus.test.junit.QuarkusTestProfile;

public class SlackSigningProfile implements QuarkusTestProfile {

    static final String SECRET = "test-signing-secret";

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of("qlawkus.messaging.slack.signing-secret", SECRET);
    }
}
