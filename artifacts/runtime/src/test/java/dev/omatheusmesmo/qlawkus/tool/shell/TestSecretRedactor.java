package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.Map;

public final class TestSecretRedactor {

    private TestSecretRedactor() {
    }

    public static SecretRedactor withSecrets(Map<String, String> secrets) {
        return new SecretRedactor(new ChildEnvironment(null, null, RunAsLauncher.disabled()) {
            @Override
            public Map<String, String> configuredSecrets() {
                return secrets;
            }
        });
    }
}
