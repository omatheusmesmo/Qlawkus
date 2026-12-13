package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.Map;

public final class TestSecretRedactor {

    private TestSecretRedactor() {
    }

    public static SecretRedactor withSecrets(Map<String, String> secrets) {
        SecretRedactor redactor = new SecretRedactor();
        redactor.childEnvironment = new ChildEnvironment() {
            @Override
            public Map<String, String> configuredSecrets() {
                return secrets;
            }
        };
        return redactor;
    }
}
