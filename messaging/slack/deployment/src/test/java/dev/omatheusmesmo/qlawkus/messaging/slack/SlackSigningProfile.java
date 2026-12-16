package dev.omatheusmesmo.qlawkus.messaging.slack;

import io.quarkus.test.junit.QuarkusTestProfile;
import java.util.Map;

public class SlackSigningProfile implements QuarkusTestProfile {

    static final String SECRET = "test-signing-secret";

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of("qlawkus.messaging.slack.signing-secret", SECRET);
    }
}
