package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.shell.GitHubCommandBroker;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubIdentity;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubIdentityLookup;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;

/** The owner's API for the GitHub connection, over HTTP. */
@QuarkusTest
class GitHubConnectionApiTest {

    private static final String GITHUB = "/api/admin/github";

    private static final String TOKEN = "api-example-token";

    @InjectMock
    GitHubIdentityLookup accounts;

    @InjectMock
    RunAsLauncher runAs;

    @InjectMock
    GitHubCommandBroker broker;

    private static RequestSpecification admin() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    @BeforeEach
    void knowOneAccount() {
        when(runAs.enabled()).thenReturn(true);
        when(accounts.lookup(TOKEN)).thenReturn(Optional.of(new GitHubIdentity("octocat", 583231L, null, null)));
    }

    @AfterEach
    void disconnect() {
        admin().when().delete(GITHUB).then().statusCode(200);
    }

    @Test
    void anonymousCallersReachNothing() {
        given().when().get(GITHUB).then().statusCode(401);
        given().when().get(GITHUB + "/audit").then().statusCode(401);
        given().contentType(ContentType.JSON).body("{\"token\":\"" + TOKEN + "\"}").when().put(GITHUB).then().statusCode(401);
        given().when().delete(GITHUB).then().statusCode(401);
    }

    @Test
    void theOwnerConnectsSeesTheAccountAndDisconnects() {
        admin().contentType(ContentType.JSON).body("{\"token\":\"" + TOKEN + "\",\"gitName\":\"Example Bot\"}")
                .when().put(GITHUB).then().statusCode(200)
                .body("status", equalTo("APPLIED"))
                .body("message", containsString("@octocat"))
                .body(not(containsString(TOKEN)));

        admin().when().get(GITHUB).then().statusCode(200)
                .body("connected", equalTo(true))
                .body("login", equalTo("octocat"))
                .body("gitName", equalTo("Example Bot"))
                .body("source", equalTo("owner"))
                .body(not(containsString(TOKEN)));
        admin().when().get("/api/admin/secrets").then().statusCode(200)
                .body(containsString("qlawkus.github.owner"))
                .body(not(containsString(TOKEN)));

        admin().when().delete(GITHUB).then().statusCode(200).body("status", equalTo("APPLIED"));
        admin().when().get(GITHUB).then().body("connected", equalTo(false)).body("login", nullValue());
        admin().when().get(GITHUB + "/audit").then().statusCode(200)
                .body("[0].actor", equalTo("admin-api:qlawkus"))
                .body("[0].before", equalTo("@octocat"))
                .body("[0].after", equalTo("none"))
                .body(not(containsString(TOKEN)));
    }

    @Test
    void thePermissionsPageShowsTheAccountAndNeverTheToken() {
        page().body(containsString("not connected"))
                .body(containsString("hx-put=\"/api/admin/github\""))
                .body(not(containsString("hx-delete=\"/api/admin/github\"")));

        admin().contentType(ContentType.URLENC).formParam("token", TOKEN).formParam("gitName", "<b>Example</b>")
                .when().put(GITHUB).then().statusCode(200);

        page().body(containsString("@octocat"))
                .body(containsString("hx-delete=\"/api/admin/github\""))
                .body(containsString("&lt;b&gt;Example&lt;/b&gt;"))
                .body(containsString("github owner"))
                .body(not(containsString("<b>Example</b>")))
                .body(not(containsString("from the configuration")))
                .body(not(containsString(TOKEN)));
    }

    @Test
    void withoutRunAsThePageSaysWhatIsMissing() {
        when(runAs.enabled()).thenReturn(false);

        page().body(containsString("Connecting needs"))
                .body(not(containsString("hx-put=\"/api/admin/github\"")));
    }

    private static ValidatableResponse page() {
        return ConsoleAuth.session().when().get("/console/permissions/live").then().statusCode(200);
    }

    @Test
    void aRefusedTokenAnswersWithTheReason() {
        admin().contentType(ContentType.URLENC).formParam("token", "refused-example-token")
                .when().put(GITHUB).then().statusCode(400)
                .body("error", containsString("Nothing was saved"))
                .body(not(containsString("refused-example-token")));
    }
}
