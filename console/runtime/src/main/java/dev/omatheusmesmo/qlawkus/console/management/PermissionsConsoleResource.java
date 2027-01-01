package dev.omatheusmesmo.qlawkus.console.management;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.dto.PermissionAuditView;
import dev.omatheusmesmo.qlawkus.guard.ExposureConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditEntry;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionOverview;
import dev.omatheusmesmo.qlawkus.permission.PermissionPresets;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.permission.SessionPair;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrants;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressHosts;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressStartup;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubConnection;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubConnectionService;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * Owner-facing permission matrix and audit history. The page and its live fragment only read
 * {@link PermissionService}, {@link EgressHosts} and {@link GitHubConnection}; every write is an HTMX request to the admin API.
 */
@Path("/console/permissions")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class PermissionsConsoleResource {

    private static final Map<String, String> PRESET_SUMMARIES = Map.of(
            "readonly", "Reads run. Creating, changing, deleting, sending and running are denied.",
            "ask-writes", "Reads and creates run. Updates, deletes, sends and executions wait for your approval.",
            "trusted", "Everything runs without asking.");

    private final Template page;
    private final Template live;
    private final PermissionService permissions;
    private final ExposureConfig exposure;
    private final EgressHosts hosts;
    private final EgressStartup network;
    private final GitHubConnection github;
    private final GitHubConnectionService githubChanges;
    private final RunAsLauncher runAs;

    @Inject
    public PermissionsConsoleResource(@Location("console/permissions.html") Template page,
            @Location("console/permissions-live.html") Template live, PermissionService permissions,
            ExposureConfig exposure, EgressHosts hosts, EgressStartup network, GitHubConnection github,
            GitHubConnectionService githubChanges, RunAsLauncher runAs) {
        this.page = page;
        this.live = live;
        this.permissions = permissions;
        this.exposure = exposure;
        this.hosts = hosts;
        this.network = network;
        this.github = github;
        this.githubChanges = githubChanges;
        this.runAs = runAs;
    }

    @GET
    public TemplateInstance page() {
        return render(page).data("active", "permissions");
    }

    /** The grid, presets, tool exceptions and audit history, re-read in place after a change. */
    @GET
    @Path("live")
    public TemplateInstance live() {
        return render(live);
    }

    private TemplateInstance render(Template template) {
        PermissionOverview overview = permissions.overview();
        List<MatrixRow> rows = new ArrayList<>();
        rows.add(row("default", "Operation defaults", true, overview.defaults()));
        overview.groups().forEach(group -> rows.add(row(group.group(), group.group(), false, group.cells())));
        List<ToolOverride> tools = overview.tools().keySet().stream()
                .map(tool -> {
                    PermissionService.Explanation explanation = permissions.explain(tool);
                    return new ToolOverride(tool, explanation.group(), label(explanation.accessClass().name()),
                            explanation.level().label(), String.join(" ", explanation.reasons()));
                })
                .toList();
        List<PermissionAuditView> audit = Stream
                .of(permissions.audit(), hosts.audit(), githubChanges.audit()).flatMap(List::stream)
                .sorted(Comparator.comparing(PermissionAuditEntry::at).reversed()).limit(100)
                .map(PermissionAuditView::of).toList();
        return template
                .data("operations", Arrays.stream(AccessClass.values())
                        .map(operation -> new OperationColumn(label(operation.name()))).toList())
                .data("rows", rows)
                .data("presets", presetCards(overview.preset()))
                .data("currentPreset", overview.preset() == null ? "custom" : overview.preset())
                .data("toolOverrides", tools)
                .data("grants", permissions.grants().stream().map(GrantRow::of).toList())
                .data("sessionPairs", permissions.sessionPairs().stream().map(PairRow::of).toList())
                .data("asksAfterReading", exposure.exposure() == ExposureConfig.Exposure.ASK)
                .data("reach", network.reach().map(Enum::name).orElse("UNKNOWN"))
                .data("hosts", hosts.list())
                .data("github", github.current().map(GitHubAccount::of).orElse(null))
                .data("githubOwned", github.ownedByOwner())
                .data("githubPossible", runAs.enabled())
                .data("audit", audit);
    }

    private static List<PresetCard> presetCards(String current) {
        return PermissionPresets.names().stream()
                .map(name -> new PresetCard(name, PRESET_SUMMARIES.get(name), name.equals(current)))
                .toList();
    }

    private static MatrixRow row(String group, String label, boolean defaults,
            Map<AccessClass, PermissionOverview.Cell> cells) {
        List<MatrixCell> values = new ArrayList<>();
        for (AccessClass operation : AccessClass.values()) {
            PermissionOverview.Cell cell = cells.get(operation);
            PermissionLevel current = cell.level();
            List<LevelChoice> choices = Arrays.stream(PermissionLevel.values())
                    .map(level -> new LevelChoice(level.label(), level == current))
                    .toList();
            values.add(new MatrixCell(operation.name().toLowerCase(Locale.ROOT), label(operation.name()), group,
                    current.label(), choices, cell.source(), cell.tools()));
        }
        return new MatrixRow(group, label, defaults, values);
    }

    private static String label(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    /** What the page shows of the connection, which leaves the token out of its reach. */
    public record GitHubAccount(String login, String gitName, String gitEmail) {

        private static GitHubAccount of(GitHubConnection.Connection connection) {
            return new GitHubAccount(connection.login().orElse(null), connection.gitName().orElse(null),
                    connection.gitEmail().orElse(null));
        }
    }

    public record MatrixRow(String group, String label, boolean defaults, List<MatrixCell> cells) {
    }

    public record MatrixCell(String operation, String label, String group, String level,
            List<LevelChoice> choices, String source, int tools) {
    }

    public record LevelChoice(String level, boolean current) {
    }

    public record OperationColumn(String label) {
    }

    public record PresetCard(String name, String summary, boolean current) {
    }

    public record ToolOverride(String tool, String group, String operation, String level, String explanation) {
    }

    /** What the page shows of one temporary grant in force. */
    public record GrantRow(String id, String tool, String conversation, String expiresAt) {

        private static GrantRow of(TemporaryGrants.Grant grant) {
            return new GrantRow(grant.id(), grant.tool(), grant.conversation(), grant.expiresAt().toString());
        }
    }

    /** What the page shows of one granted session pair. */
    public record PairRow(String first, String second) {

        private static PairRow of(SessionPair pair) {
            return new PairRow(pair.first(), pair.second());
        }
    }
}
