package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;
import java.util.Optional;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.dto.WorkspaceRepositories;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceDiff;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import io.smallrye.common.annotation.Blocking;

/**
 * Read-only review page for uncommitted changes in the workspace git repositories. Comments never post automatically:
 * the browser stores a draft in {@code sessionStorage} and opens {@code /console/chat} so the owner sends it. Only a
 * repository of the list is opened, never the text of the address.
 */
@Path("/console/changes")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class ChangesConsoleResource {

    private static final String NOT_LISTED = "That repository is not one of the workspace repositories listed here.";

    private final Template page;
    private final WorkspaceDiff workspace;

    public ChangesConsoleResource(@Location("console/changes.html") Template page, WorkspaceDiff workspace) {
        this.page = page;
        this.workspace = workspace;
    }

    @GET
    @Blocking
    public TemplateInstance page(@QueryParam("repository") String repository) {
        WorkspaceRepositories found = workspace.repositories();
        List<String> repositories = found.repositories();
        String wanted = repository == null || repository.isBlank() ? null : repository.strip();
        Optional<String> selected = repositories.stream()
                .filter(listed -> wanted == null || listed.equals(wanted))
                .findFirst();

        ChangesView changes = null;
        String error = selected.isEmpty() && wanted != null ? NOT_LISTED : null;
        if (selected.isPresent()) {
            switch (workspace.diff(selected.get())) {
                case WorkspaceDiff.Outcome.Found diff -> changes = ChangesView.of(diff.view());
                case WorkspaceDiff.Outcome.Refused refused -> error = refused.reason();
                case WorkspaceDiff.Outcome.Missing missing -> error = missing.reason();
                case WorkspaceDiff.Outcome.Failed failed -> error = failed.reason();
            }
        }

        return page.data("active", "changes")
                .data("repositories", repositories)
                .data("repositoriesTruncated", found.truncated())
                .data("selectedRepository", selected.orElse(""))
                .data("changes", changes)
                .data("error", error);
    }
}
