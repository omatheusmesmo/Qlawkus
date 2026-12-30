package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.io.StringReader;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.compose.ConfigOverridesAdminService;
import dev.omatheusmesmo.qlawkus.config.RuntimeToggleWriter;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.secrets.SecretPropertyCatalog;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** What the owner changed on this instance. What comes from the environment belongs to the place it runs in. */
@ApplicationScoped
class SettingsExport implements ExportPart {

    private final RuntimeToggleWriter runtime;
    private final ConfigOverridesAdminService build;
    private final PermissionService permissions;
    private final InstanceSecrets secrets;

    @Inject
    SettingsExport(RuntimeToggleWriter runtime, ConfigOverridesAdminService build, PermissionService permissions,
            InstanceSecrets secrets) {
        this.runtime = runtime;
        this.build = build;
        this.permissions = permissions;
        this.secrets = secrets;
    }

    @Override
    public String name() {
        return "settings";
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        settings(sink, "runtime.json", runtime.all());
        settings(sink, "build.json", parsed(build.currentState().active()));
        sink.json("permissions.json", permissions.changesByTheOwner());
    }

    /** What the keystore holds now can still have an older value here, which no mask would know. */
    private void settings(ExportSink sink, String path, Map<String, String> settings) throws IOException {
        ObjectNode node = JsonMapper.shared().createObjectNode();
        Set<String> secret = secrets.byName().keySet();
        new TreeMap<>(settings).forEach((name, value) -> {
            if (!SecretPropertyCatalog.isSecret(name) && !secret.contains(name)) {
                node.put(name, value);
            }
        });
        if (!node.isEmpty()) {
            sink.json(path, node);
        }
    }

    private static Map<String, String> parsed(String properties) throws IOException {
        Properties parsed = new Properties();
        if (properties != null) {
            parsed.load(new StringReader(properties));
        }
        return parsed.stringPropertyNames().stream()
                .collect(TreeMap::new, (all, name) -> all.put(name, parsed.getProperty(name)), Map::putAll);
    }
}
