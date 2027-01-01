package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.dto.WorkspaceDiffView;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange.Status;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceRepositories;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceDiff;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceDiff.Outcome;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The workspace changes review page: authentication, repository and hunk rendering, and escaping of markup inside
 * changed lines, file names and repository names.
 */
@QuarkusTest
class ChangesConsoleTest {

    @InjectMock
    WorkspaceDiff workspace;

    @Test
    void thePageIsPrivateToTheOwner() {
        ConsoleAuth.assertRequiresLogin("/console/changes");
    }

    @Test
    void markupInALineAFileNameAndARepositoryNameRendersAsText() {
        String repo = "repo-<script>alert('repo')</script>";
        String file = "<script>alert('file')</script>.txt";
        String diff = """
                diff --git a/file b/file
                --- a/file
                +++ b/file
                @@ -1,2 +1,2 @@
                 keep
                -gone
                +<script>alert('line')</script>
                """;
        when(workspace.repositories()).thenReturn(new WorkspaceRepositories(List.of(repo), false));
        when(workspace.diff(repo)).thenReturn(new Outcome.Found(new WorkspaceDiffView(repo, List.of(
                new WorkspaceFileChange(file, null, Status.MODIFIED, false, diff, false)), false)));

        String page = ConsoleAuth.session().queryParam("repository", repo)
                .get("/console/changes").then().statusCode(200).extract().asString();

        assertThat(page, not(containsString("<script>alert('line')</script>")));
        assertThat(page, not(containsString("<script>alert('file')</script>")));
        assertThat(page, not(containsString("<script>alert('repo')</script>")));
        assertThat(page, containsString("&lt;script&gt;alert(&#39;line&#39;)&lt;/script&gt;"));
        assertThat(page, containsString("&lt;script&gt;alert(&#39;file&#39;)&lt;/script&gt;.txt"));
        assertThat(page, containsString("repo-&lt;script&gt;alert(&#39;repo&#39;)&lt;/script&gt;"));
        assertThat(page, containsString("@@ -1,2 +1,2 @@"));
        assertThat(page, allOf(containsString("data-line=\"line 2\""), containsString("data-line=\"removed line 2\"")));
    }

    @Test
    void anEmptyWorkspaceAnUnlistedAndARefusedRepositoryAreExplained() {
        when(workspace.repositories()).thenReturn(new WorkspaceRepositories(List.of(), false));

        String empty = ConsoleAuth.session().get("/console/changes").then().statusCode(200).extract().asString();
        assertThat(empty, containsString("No git repositories"));

        when(workspace.repositories()).thenReturn(new WorkspaceRepositories(List.of("demo"), false));

        String unlisted = ConsoleAuth.session().queryParam("repository", "../outside")
                .get("/console/changes").then().statusCode(200).extract().asString();
        assertThat(unlisted, containsString("not one of the workspace repositories"));
        verify(workspace, never()).diff("../outside");

        when(workspace.diff("demo")).thenReturn(new Outcome.Refused("The path leads outside the workspace."));

        String refused = ConsoleAuth.session().queryParam("repository", "demo")
                .get("/console/changes").then().statusCode(200).extract().asString();
        assertThat(refused, containsString("The path leads outside the workspace."));
    }

    @Test
    void theChangesScriptBuildsNoMarkupWithInnerHtml() {
        String script = ConsoleAuth.session().get("/console/changes.js").then().statusCode(200).extract().asString();
        String chat = ConsoleAuth.session().get("/console/chat.js").then().statusCode(200).extract().asString();

        assertThat(script, not(containsString("innerHTML")));
        assertThat(script, containsString("sessionStorage"));
        assertThat(chat, containsString("qlawkus-chat-draft"));
    }
}
