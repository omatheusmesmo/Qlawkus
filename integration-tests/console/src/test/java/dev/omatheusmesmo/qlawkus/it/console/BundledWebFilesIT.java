package dev.omatheusmesmo.qlawkus.it.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.quarkus.test.junit.QuarkusIntegrationTest;
import io.restassured.response.Response;

/**
 * Only the packaged application can answer this: Quarkus takes unused files out of a dependency when it packages,
 * and a {@code @QuarkusTest} still serves them.
 */
@QuarkusIntegrationTest
class BundledWebFilesIT {

    @ParameterizedTest
    @ValueSource(strings = {
            "mermaid/dist/mermaid.min.js", "mermaid/LICENSE", "mermaid/THIRD_PARTY_NOTICES",
            "dompurify/dist/purify.min.js", "dompurify/LICENSE", "dompurify/LICENSE-MPL",
            "marked/lib/marked.umd.js", "marked/LICENSE",
            "at/xterm/xterm/lib/xterm.js", "at/xterm/xterm/css/xterm.css", "at/xterm/xterm/LICENSE",
            "at/xterm/addon-fit/lib/addon-fit.js", "at/xterm/addon-fit/LICENSE" })
    void aFileTheConsoleNeedsIsServed(String file) {
        Response response = ConsoleAuth.session().get("/_static/" + file);
        assertEquals(200, response.statusCode());
        assertTrue(response.asByteArray().length > 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "mermaid/dist/mermaid.js", "mermaid/dist/mermaid.min.js.map", "mermaid/dist/mermaid.esm.min.mjs",
            "dompurify/dist/purify.js", "marked/lib/marked.esm.js",
            "at/xterm/xterm/lib/xterm.js.map", "at/xterm/xterm/lib/xterm.mjs",
            "at/xterm/addon-fit/lib/addon-fit.js.map" })
    void aFileNoPageLoadsIsNotBundled(String file) {
        assertEquals(404, ConsoleAuth.session().get("/_static/" + file).statusCode());
    }
}
