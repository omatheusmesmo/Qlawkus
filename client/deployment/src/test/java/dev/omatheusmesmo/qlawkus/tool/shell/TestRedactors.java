package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

/** A {@link SecretRedactor} for unit tests outside this package: the shapes it knows, and no configured secrets. */
public final class TestRedactors {

    private TestRedactors() {
    }

    public static SecretRedactor withNoConfiguredSecrets() {
        return withSecrets(Map.of());
    }

    public static SecretRedactor withSecrets(Map<String, String> secrets) {
        ChildEnvironment environment = mock(ChildEnvironment.class);
        when(environment.configuredSecrets()).thenReturn(secrets);
        SecretRedactor redactor = new SecretRedactor();
        redactor.childEnvironment = environment;
        return redactor;
    }
}
