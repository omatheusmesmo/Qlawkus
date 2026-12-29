package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.Map;
import java.util.Set;

public final class TestSecretRedactor {

    private TestSecretRedactor() {
    }

    public static SecretRedactor withSecrets(Map<String, String> secrets) {
        return new SecretRedactor(new ChildEnvironment(null, null, RunAsLauncher.disabled(), null) {
            @Override
            public Map<String, String> configuredSecrets() {
                return secrets;
            }

            @Override
            Set<String> formerSecrets() {
                return Set.of();
            }
        });
    }
}
