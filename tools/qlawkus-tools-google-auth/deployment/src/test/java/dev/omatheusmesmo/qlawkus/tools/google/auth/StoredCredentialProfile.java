package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Map;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import io.quarkus.test.junit.QuarkusTestProfile;

/**
 * Boots over a keystore that an earlier run left behind with a Google credential in it, the state a
 * restarted container starts from.
 */
public class StoredCredentialProfile implements QuarkusTestProfile {

    static final String REFRESH_TOKEN = "refresh-token-from-an-earlier-run";
    static final String SCOPES = "openid email";

    private static final char[] PASSWORD = "restart-test".toCharArray();

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
                "qlawkus.secrets.keystore-path", seededKeystore().toString(),
                "qlawkus.secrets.keystore-password", String.valueOf(PASSWORD));
    }

    private static Path seededKeystore() {
        String credential = "{\"refreshToken\":\"%s\",\"grantedScopes\":\"%s\",\"reauthorizationRequired\":false}"
                .formatted(REFRESH_TOKEN, SCOPES);
        try {
            Path file = Files.createTempDirectory("qlawkus-google-restart").resolve("secrets.p12");
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, PASSWORD);
            store.setEntry("qlawkus.google-credential",
                    new KeyStore.SecretKeyEntry(SecretKeyFactory.getInstance("PBE")
                            .generateSecret(new PBEKeySpec(credential.toCharArray()))),
                    new KeyStore.PasswordProtection(PASSWORD));
            try (OutputStream out = Files.newOutputStream(file)) {
                store.store(out, PASSWORD);
            }
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
