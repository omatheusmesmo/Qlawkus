package dev.omatheusmesmo.qlawkus.it.markdown;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import io.restassured.specification.RequestSpecification;

/**
 * Writes, lists and deletes a keystore secret through the admin API of the packaged application, which is
 * the GraalVM native image under {@code -Pnative}. The JVM tests of this module cover the same behavior,
 * but a missing reflection, resource or security provider registration for the PKCS12 store shows up only
 * in the binary, as a lost secret on a user's machine. The keystore directory and password are created
 * before the application starts, which is what an install with a mounted keystore looks like.
 */
@QuarkusIntegrationTest
@QuarkusTestResource(value = KeystoreSecretIT.EmptyKeystore.class, restrictToAnnotatedClass = true)
class KeystoreSecretIT {

    private static final String SECRETS = "/api/admin/secrets";
    private static final String ALIAS = "qlawkus.it.MixedCaseSecret";
    private static final String STORED_ALIAS = "qlawkus.it.mixedcasesecret";

    @Test
    void aSecretIsWrittenListedAndDeletedInTheKeystore() {
        Path keystore = EmptyKeystore.keystore;
        assertTrue(Files.notExists(keystore), "the keystore does not exist before the first write");

        owner().body(Map.of("alias", ALIAS, "value", "value-of-" + UUID.randomUUID()))
                .put(SECRETS).then().statusCode(204);

        owner().get(SECRETS).then().statusCode(200).body("aliases", hasItem(STORED_ALIAS));
        assertTrue(Files.isRegularFile(keystore), "the write created the keystore file");
        assertEquals("rw-------", permissions(keystore));

        owner().queryParam("alias", STORED_ALIAS).delete(SECRETS).then().statusCode(204);
        owner().get(SECRETS).then().statusCode(200).body("aliases", not(hasItem(STORED_ALIAS)));
    }

    @Test
    void theSecretsEndpointRequiresAuthentication() {
        given().get(SECRETS).then().statusCode(401);
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType("application/json");
    }

    private static String permissions(Path file) {
        try {
            return PosixFilePermissions.toString(Files.getPosixFilePermissions(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static class EmptyKeystore implements QuarkusTestResourceLifecycleManager {

        static Path keystore;

        @Override
        public Map<String, String> start() {
            try {
                Path directory = Files.createTempDirectory("qlawkus-keystore-it");
                keystore = directory.resolve("secrets.p12");
                return Map.of(
                        "qlawkus.secrets.keystore-path", keystore.toString(),
                        "qlawkus.secrets.keystore-password", UUID.randomUUID().toString());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void stop() {
            if (keystore == null) {
                return;
            }
            try {
                Files.deleteIfExists(keystore);
                Files.deleteIfExists(keystore.getParent());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
