package dev.omatheusmesmo.qlawkus.console.management;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.dto.PermissionAuditView;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionOverview;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/** Owner-facing permission matrix and audit history. Writes go through the single PermissionService. */
@Path("/console/permissions")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class PermissionsConsoleResource {

    private static final List<String> PRESETS = List.of("readonly", "ask-writes", "trusted");

    private final Template page;
    private final PermissionService permissions;

    @Inject
    public PermissionsConsoleResource(@Location("console/permissions.html") Template page,
            PermissionService permissions) {
        this.page = page;
        this.permissions = permissions;
    }

    @GET
    public TemplateInstance page() {
        return render();
    }

    private TemplateInstance render() {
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
        List<PermissionAuditView> audit = permissions.audit().stream().limit(100)
                .map(PermissionAuditView::of).toList();
        return page.data("active", "permissions")
                .data("operations", Arrays.stream(AccessClass.values())
                        .map(operation -> new OperationColumn(label(operation.name()))).toList())
                .data("rows", rows)
                .data("presets", PRESETS)
                .data("currentPreset", overview.preset() == null ? "custom" : overview.preset())
                .data("toolOverrides", tools)
                .data("audit", audit);
    }

    private static MatrixRow row(String group, String label, boolean defaults,
            Map<AccessClass, PermissionOverview.Cell> cells) {
        List<MatrixCell> values = new ArrayList<>();
        for (AccessClass operation : AccessClass.values()) {
            PermissionOverview.Cell cell = cells.get(operation);
            PermissionLevel current = cell.level();
            PermissionLevel next = PermissionLevel.values()[(current.ordinal() + 1) % PermissionLevel.values().length];
            values.add(new MatrixCell(operation.name().toLowerCase(Locale.ROOT), label(operation.name()), group,
                    current.label(), next.label(), cell.source(), cell.tools()));
        }
        return new MatrixRow(group, label, defaults, values);
    }

    private static String label(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    public record MatrixRow(String group, String label, boolean defaults, List<MatrixCell> cells) {
    }

    public record MatrixCell(String operation, String label, String group, String level, String nextLevel,
            String source, int tools) {
    }

    public record OperationColumn(String label) {
    }

    public record ToolOverride(String tool, String group, String operation, String level, String explanation) {
    }
}
