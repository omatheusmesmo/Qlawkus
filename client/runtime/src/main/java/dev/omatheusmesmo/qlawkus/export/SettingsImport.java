package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.compose.ConfigOverridesAdminService;
import dev.omatheusmesmo.qlawkus.config.RuntimeToggleWriter;
import dev.omatheusmesmo.qlawkus.config.metadata.ConfigMetadataIndex;
import dev.omatheusmesmo.qlawkus.config.metadata.ConfigPropertyMetadata;
import dev.omatheusmesmo.qlawkus.dto.ConfigOverridesState;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionOverview;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Outcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.runtime.annotations.ConfigPhase;
import tools.jackson.databind.JsonNode;

/**
 * The settings and the tool permissions the owner had changed. An archive never makes the agent less careful: a setting
 * that guards it stays out, and a permission that would allow more than now becomes a question to the owner. What is set
 * here and not in the archive stays in either mode, because taking it away could loosen something too.
 */
@ApplicationScoped
class SettingsImport implements ImportPart {

    private static final AgentDeliveryContext.Snapshot NO_ORIGIN = new AgentDeliveryContext.Snapshot(null, null, null);

    private final RuntimeToggleWriter runtime;
    private final ConfigOverridesAdminService build;
    private final ConfigMetadataIndex documented;
    private final PermissionService permissions;

    @Inject
    SettingsImport(RuntimeToggleWriter runtime, ConfigOverridesAdminService build, ConfigMetadataIndex documented,
            PermissionService permissions) {
        this.runtime = runtime;
        this.build = build;
        this.documented = documented;
        this.permissions = permissions;
    }

    @Override
    public String name() {
        return "settings";
    }

    @Override
    public boolean onlyWhenAsked() {
        return true;
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries, ImportMode mode) throws IOException {
        Map<String, JsonNode> settings = new TreeMap<>();
        for (String file : List.of("runtime.json", "build.json")) {
            entries.json(file).ifPresent(values -> values.properties()
                    .forEach(setting -> settings.put(setting.getKey(), setting.getValue())));
        }
        List<ImportItem> items = new ArrayList<>();
        Map<String, String> here = settings.isEmpty() ? Map.of() : here();
        settings.forEach((name, value) -> items.add(setting(name, value, here.get(name), mode)));
        Optional<JsonNode> levels = entries.json("permissions.json");
        if (levels.isPresent()) {
            permissions(levels.get(), mode, items);
        }
        return items;
    }

    @Override
    public List<String> finish() {
        return List.of("settings apply after a restart, and the ones of the build after a rebuild");
    }

    private Map<String, String> here() throws IOException {
        Map<String, String> here = new TreeMap<>();
        ConfigOverridesState built = build.currentState();
        for (String document : new String[] { built.active(), built.staged() }) {
            if (document != null) {
                Properties parsed = new Properties();
                parsed.load(new StringReader(document));
                parsed.stringPropertyNames().forEach(name -> here.put(name, parsed.getProperty(name)));
            }
        }
        here.putAll(runtime.all());
        return here;
    }

    private ImportItem setting(String name, JsonNode archived, String here, ImportMode mode) {
        if (!ImportableSettings.includes(name)) {
            return ImportItem.skip(name, "it guards this agent or belongs to the place it runs in, so set it here yourself");
        }
        Optional<ConfigPropertyMetadata> known = documented.find(name);
        if (known.isEmpty() || !archived.isString()) {
            return ImportItem.skip(name, "this release has no such setting");
        }
        String value = archived.asString();
        if (value.contains(SecretRedactor.MASK)) {
            return ImportItem.skip(name, "the export had hidden its value");
        }
        if (value.equals(here)) {
            return ImportItem.unchanged(name);
        }
        if (here != null && mode == ImportMode.ADD) {
            return ImportItem.skip(name, "it is set to something else here");
        }
        return ImportItem.add(name, () -> save(name, value, known.get().phase()));
    }

    private void save(String name, String value, ConfigPhase phase) {
        if (phase == ConfigPhase.RUN_TIME) {
            runtime.setToggle(name, value);
            return;
        }
        try {
            build.stageOne(name, value);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private interface Change {
        Outcome apply();
    }

    /** The narrow entries first: a cell that follows the default would change with it before its turn comes. */
    private void permissions(JsonNode document, ImportMode mode, List<ImportItem> items) {
        PermissionState archived;
        try {
            archived = PermissionStateFile.read(document);
        } catch (IllegalArgumentException e) {
            items.add(ImportItem.skip("permissions", "they are not permissions this release can read"));
            return;
        }
        PermissionState mine = permissions.changes();
        PermissionOverview now = permissions.overview();
        new TreeMap<>(archived.tools()).forEach((tool, level) -> items.add(permission("tool " + tool, level,
                permissions.explain(tool).level(), mine.tools().get(tool), mode,
                () -> permissions.setTool(tool, level.label(), Actor.archive(), NO_ORIGIN))));
        new TreeMap<>(archived.groups()).forEach((group, cells) -> new TreeMap<>(cells).forEach((operation, level) -> {
            Optional<PermissionOverview.Group> there = now.groups().stream().filter(one -> one.group().equals(group))
                    .findFirst();
            String name = "permission " + group + " " + label(operation);
            items.add(there.isEmpty() ? ImportItem.skip(name, "this agent has no such tools")
                    : permission(name, level, there.get().cells().get(operation).level(),
                            mine.groups().getOrDefault(group, Map.of()).get(operation), mode,
                            () -> permissions.set(group, label(operation), level.label(), Actor.archive(), NO_ORIGIN)));
        }));
        new TreeMap<>(archived.defaults()).forEach((operation, level) -> items.add(permission(
                "permission " + PermissionService.DEFAULT_GROUP + " " + label(operation), level,
                now.defaults().get(operation).level(), mine.defaults().get(operation), mode,
                () -> permissions.set(PermissionService.DEFAULT_GROUP, label(operation), level.label(), Actor.archive(),
                        NO_ORIGIN))));
    }

    /**
     * @param now what holds at this moment, wherever it comes from
     * @param mine what the owner set here for exactly this, or {@code null}
     */
    private static ImportItem permission(String name, PermissionLevel archived, PermissionLevel now, PermissionLevel mine,
            ImportMode mode, Change change) {
        if (now == archived) {
            return ImportItem.unchanged(name);
        }
        if (mine != null && mode == ImportMode.ADD) {
            return ImportItem.skip(name, "you set it to " + mine.label() + " here");
        }
        Runnable run = () -> {
            Outcome outcome = change.apply();
            if (outcome.status() == PermissionService.Status.REJECTED) {
                throw new IllegalStateException(outcome.message());
            }
        };
        return now.isStricterThan(archived)
                ? ImportItem.ask(name, "it would go from " + now.label() + " to " + archived.label()
                        + ", so it waits for you among the approvals", run)
                : ImportItem.add(name, run);
    }

    private static String label(AccessClass operation) {
        return operation.name().toLowerCase(Locale.ROOT);
    }
}
