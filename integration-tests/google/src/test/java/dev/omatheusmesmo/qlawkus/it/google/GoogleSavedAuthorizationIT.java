package dev.omatheusmesmo.qlawkus.it.google;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.junit.jupiter.api.Test;

/**
 * Starts the packaged application, the GraalVM native image under {@code -Pnative}, on a keystore that
 * already holds the saved Google authorization, which is what a restart looks like for an install with no
 * database. The JVM tests prove the same credential handling, but only the binary shows a missing
 * PKCS12, reflection or security provider registration, as a lost Google connection on a user's machine.
 * The OAuth token endpoint points at a local stub that records the renewal the stored refresh token causes.
 */
@QuarkusIntegrationTest
@QuarkusTestResource(value = GoogleSavedAuthorizationIT.SavedAuthorization.class, restrictToAnnotatedClass = true)
class GoogleSavedAuthorizationIT {

    @TestHTTPResource
    URI baseUri;

    @Test
    void theAuthorizationSavedBeforeBootIsReportedAndRenewedWithItsRefreshToken() throws Exception {
        String auth = Base64.getEncoder().encodeToString("qlawkus:qlawkus-test".getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> diagnostics = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder().uri(URI.create(baseUri + "api/admin/diagnostics"))
                        .header("Authorization", "Basic " + auth).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, diagnostics.statusCode(), diagnostics.body());
        assertTrue(diagnostics.body().contains("vault=keystore authorized=yes"),
                "the saved authorization is not reported: " + diagnostics.body());

        long deadline = System.nanoTime() + 30_000_000_000L;
        while (SavedAuthorization.requests.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(250);
        }
        assertTrue(SavedAuthorization.requests.stream()
                        .anyMatch(body -> body.contains("refresh_token=" + SavedAuthorization.REFRESH_TOKEN)),
                "the stub received no renewal carrying the stored refresh token: " + SavedAuthorization.requests);
    }

    public static class SavedAuthorization implements QuarkusTestResourceLifecycleManager {

        static final String REFRESH_TOKEN = "saved-refresh-token-" + UUID.randomUUID();
        static final List<String> requests = new CopyOnWriteArrayList<>();

        private HttpServer stub;
        private Path directory;

        @Override
        public Map<String, String> start() {
            try {
                String password = UUID.randomUUID().toString();
                directory = Files.createTempDirectory("qlawkus-google-it");
                writeKeystore(directory.resolve("secrets.p12"), password);
                stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                stub.createContext("/token", exchange -> {
                    try (exchange) {
                        requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                        byte[] body = "{\"access_token\":\"short-lived\",\"expires_in\":3600}"
                                .getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200, body.length);
                        exchange.getResponseBody().write(body);
                    }
                });
                stub.start();
                return Map.of(
                        "qlawkus.secrets.keystore-path", directory.resolve("secrets.p12").toString(),
                        "qlawkus.secrets.keystore-password", password,
                        "qlawkus.google.auth.client-id", "it-client-id",
                        "qlawkus.google.auth.client-secret", "it-client-secret",
                        "qlawkus.google.vault.renewal-interval-seconds", "1",
                        "quarkus.rest-client.google-device-flow.url", "http://127.0.0.1:" + stub.getAddress().getPort());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private static void writeKeystore(Path file, String password) {
            String credential = "{\"refreshToken\":\"" + REFRESH_TOKEN
                    + "\",\"grantedScopes\":\"openid email\",\"reauthorizationRequired\":false}";
            try {
                KeyStore keyStore = KeyStore.getInstance("PKCS12");
                keyStore.load(null, password.toCharArray());
                keyStore.setEntry("qlawkus.google-credential",
                        new KeyStore.SecretKeyEntry(SecretKeyFactory.getInstance("PBE")
                                .generateSecret(new PBEKeySpec(credential.toCharArray()))),
                        new KeyStore.PasswordProtection(password.toCharArray()));
                try (var out = Files.newOutputStream(file)) {
                    keyStore.store(out, password.toCharArray());
                }
            } catch (GeneralSecurityException | IOException e) {
                throw new IllegalStateException("cannot seed the keystore of the test", e);
            }
        }

        @Override
        public void stop() {
            if (stub != null) {
                stub.stop(0);
            }
            if (directory != null) {
                try (var files = Files.list(directory)) {
                    for (Path file : files.toList()) {
                        Files.deleteIfExists(file);
                    }
                    Files.deleteIfExists(directory);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }
}
