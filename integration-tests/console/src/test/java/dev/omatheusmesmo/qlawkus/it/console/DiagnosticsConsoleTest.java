package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.not;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class DiagnosticsConsoleTest {

    @Inject
    ControllableContributor contributor;

    @AfterEach
    void restore() {
        contributor.recover();
    }

    @Test
    void requiresAuthentication() {
        given().redirects().follow(false)
                .when().get("/console/diagnostics")
                .then().statusCode(302)
                .header("Location", endsWith("/console/login"));
    }

    @Test
    void listsDegradedContributorsFirstWithActionAndEscapesText() {
        contributor.degrade("state=missing", "Run POST /api/admin/cognition/reconcile for <script>alert(1)</script>.");

        String body = ConsoleAuth.session().get("/console/diagnostics")
                .then().statusCode(200)
                .extract().asString();

        assertThat(body, containsString("needs attention"));
        assertThat(body, containsString("Degraded"));
        assertThat(body, containsString("OK"));
        assertThat(body, containsString("dot-down"));
        assertThat(body, containsString("dot-up"));
        assertThat(body, containsString("/console/cognition"));
        assertThat(body, containsString("&lt;script&gt;alert(1)&lt;/script&gt;"));
        assertThat(body, not(containsString("<script>alert(1)</script>")));

        int degradedRow = body.indexOf("data-subsystem=\"z-fixture\"");
        int coreRow = body.indexOf("data-subsystem=\"core\"");
        assertThat(degradedRow, greaterThan(-1));
        assertThat(coreRow, greaterThan(degradedRow));
    }

    @Test
    void throwingContributorRendersAsUnknownAndDoesNotBreakPage() {
        contributor.throwBoom();

        String partial = ConsoleAuth.session()
                .header("HX-Request", "true")
                .get("/console/diagnostics")
                .then().statusCode(200)
                .extract().asString();

        assertThat(partial, containsString("unknown (IllegalStateException)"));
        assertThat(partial, containsString("Degraded"));
        assertThat(partial, not(containsString("<nav class=\"nav\"")));
    }

    @Test
    void overviewShowsDegradedBannerLinkingHereOnlyWhenDegraded() {
        String baseline = ConsoleAuth.session().get("/console")
                .then().statusCode(200)
                .extract().asString();
        assertThat(baseline, not(containsString("diagnostics-banner")));

        contributor.degrade("datasource=off", "Set QLAWKUS_FIXTURE in config.");
        String degraded = ConsoleAuth.session().get("/console")
                .then().statusCode(200)
                .extract().asString();

        assertThat(degraded, containsString("diagnostics-banner"));
        assertThat(degraded, containsString("href=\"/console/diagnostics\""));
        assertThat(degraded, containsString("1 subsystem needs attention."));
    }

    @ApplicationScoped
    public static class ControllableContributor implements DiagnosticsContributor {

        private volatile boolean failThrow;
        private volatile String summary;
        private volatile String action;

        void degrade(String summary, String action) {
            this.failThrow = false;
            this.summary = summary;
            this.action = action;
        }

        void throwBoom() {
            this.failThrow = true;
        }

        void recover() {
            this.failThrow = false;
            this.summary = null;
            this.action = null;
        }

        @Override
        public List<DiagnosticLine> lines() {
            if (failThrow) {
                throw new IllegalStateException("planted diagnostic failure");
            }
            if (summary == null) {
                return List.of();
            }
            return List.of(new DiagnosticLine("z-fixture", summary, DiagnosticLine.Severity.DEGRADED, action));
        }
    }
}
