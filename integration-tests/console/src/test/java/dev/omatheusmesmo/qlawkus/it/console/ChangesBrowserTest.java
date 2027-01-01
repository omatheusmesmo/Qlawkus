package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

import java.net.URL;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.Cookie;

import dev.omatheusmesmo.qlawkus.dto.WorkspaceDiffView;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange.Status;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceRepositories;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceDiff;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceDiff.Outcome;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** A comment on a diff line lands in the chat composer as a draft, without sending it. */
@QuarkusTest
@WithPlaywright
class ChangesBrowserTest {

    @InjectPlaywright
    BrowserContext context;

    @InjectMock
    WorkspaceDiff workspace;

    @TestHTTPResource
    URL base;

    private Page page;

    @BeforeEach
    void openPage() {
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        page.route("**/api/sessions/*/messages*", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200).setContentType("application/json").setBody("{\"messages\":[],\"before\":null}")));
    }

    @Test
    void aCommentOnALineBecomesTheChatComposerDraftAndMarkupStaysText() {
        String repo = "demo";
        String file = "src/App.java";
        String diff = """
                diff --git a/src/App.java b/src/App.java
                --- a/src/App.java
                +++ b/src/App.java
                @@ -1 +1,2 @@
                 keep
                +<script>window.pwned = true;</script>
                """;
        when(workspace.repositories()).thenReturn(new WorkspaceRepositories(List.of(repo), false));
        when(workspace.diff(repo)).thenReturn(new Outcome.Found(new WorkspaceDiffView(repo, List.of(
                new WorkspaceFileChange(file, null, Status.MODIFIED, false, diff, false)), false)));

        page.navigate(base + "console/changes");
        assertThat(page.locator(".diff-line-added .diff-code")).hasText("<script>window.pwned = true;</script>");
        assertNull(page.evaluate("window.pwned"));

        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Comment on line 2")).click();
        page.fill(".diff-comment-text", "Please escape this.");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Add to chat")).click();

        page.waitForURL("**/console/chat");
        assertThat(page.locator("#chat-input"))
                .hasValue("In demo, src/App.java line 2: Please escape this.");
        assertThat(page.locator("#chat-send")).isEnabled();
        assertNull(page.evaluate("window.sessionStorage.getItem('qlawkus-chat-draft')"));
    }
}
