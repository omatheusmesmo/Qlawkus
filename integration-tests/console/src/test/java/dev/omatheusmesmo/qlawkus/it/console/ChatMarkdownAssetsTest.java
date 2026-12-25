package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/**
 * The chat renders Markdown with libraries the console serves itself: the page must name them, from its own
 * origin, and every script it names must be served, so a version bump cannot leave a dead link.
 */
@QuarkusTest
class ChatMarkdownAssetsTest {

    private static final Pattern SCRIPT_SRC = Pattern.compile("<script[^>]+src=\"([^\"]+)\"");

    @Test
    void theChatPageLoadsMarkedDomPurifyAndTheRendererFromItsOwnOrigin() {
        List<String> sources = scriptSources();

        assertTrue(sources.stream().anyMatch(src -> src.contains("marked")), sources.toString());
        assertTrue(sources.stream().anyMatch(src -> src.toLowerCase().contains("purify")), sources.toString());
        assertTrue(sources.contains("/console/markdown.js"), sources.toString());
        assertTrue(sources.stream().allMatch(src -> src.startsWith("/") && !src.startsWith("//")), sources.toString());
    }

    @Test
    void everyScriptTheChatPageNamesIsServed() {
        for (String source : scriptSources()) {
            ConsoleAuth.session().get(source).then().statusCode(200);
        }
    }

    @Test
    void theChatPageDoesNotLoadMermaidUpFrontButItIsServedForTheLazyLoad() {
        assertTrue(scriptSources().stream().noneMatch(src -> src.contains("mermaid")), "mermaid loads on first use");
        ConsoleAuth.session().get("/_static/mermaid/dist/mermaid.min.js").then().statusCode(200);
    }

    @Test
    void theRendererIsServedAsJavaScript() {
        ConsoleAuth.session().get("/console/markdown.js").then().statusCode(200)
                .body(containsString("QkMarkdown"));
    }

    private static List<String> scriptSources() {
        String html = ConsoleAuth.session().get("/console/chat").then().statusCode(200).extract().asString();
        Matcher matcher = SCRIPT_SRC.matcher(html);
        List<String> sources = new ArrayList<>();
        while (matcher.find()) {
            sources.add(matcher.group(1));
        }
        return sources;
    }
}
