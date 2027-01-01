package dev.omatheusmesmo.qlawkus.it.markdown;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

/** The owner encrypts an archive and the agent takes it back, over HTTP alone. */
@QuarkusTest
class EncryptedArchiveTest {

    private static final String PASSPHRASE = "example passphrase";

    @Test
    void anEncryptedArchiveIsReadAgainOnlyWithItsPassphrase() {
        byte[] archive = owner().formParam("passphrase", PASSPHRASE).post("/api/admin/export")
                .then().statusCode(200).body(startsWith("age-encryption.org/v1\n")).extract().asByteArray();

        check(archive, PASSPHRASE).then().statusCode(200).body("complete", equalTo(true));
        check(archive, "another passphrase").then().statusCode(400).body("error", startsWith("The passphrase is wrong"));
    }

    private static Response check(byte[] archive, String passphrase) {
        return owner().multiPart("archive", "archive.zip.age", archive).multiPart("passphrase", passphrase)
                .post("/api/admin/import?dryRun=true");
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }
}
