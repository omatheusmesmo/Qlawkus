package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.compose.ConfigOverridesAdminService;
import dev.omatheusmesmo.qlawkus.config.RuntimeToggleWriter;
import dev.omatheusmesmo.qlawkus.dto.ConfigOverridesState;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import tools.jackson.databind.JsonNode;

class SettingsExportTest {

    private static final String STORED = "some.stored.name";

    @Test
    void aSettingTheKeystoreHoldsNowIsLeftOutWithTheValueItHadBefore() throws IOException {
        RuntimeToggleWriter runtime = mock(RuntimeToggleWriter.class);
        when(runtime.all()).thenReturn(Map.of("qlawkus.brand.name", "Example", STORED, "example-older-value",
                "qlawkus.embedding.api-key", "example-model-key-1"));
        ConfigOverridesAdminService build = mock(ConfigOverridesAdminService.class);
        ConfigOverridesState state = mock(ConfigOverridesState.class);
        when(build.currentState()).thenReturn(state);
        InstanceSecrets secrets = mock(InstanceSecrets.class);
        when(secrets.byName()).thenReturn(new TreeMap<>(Map.of(STORED, "example-stored-value-2")));
        ExportSink sink = mock(ExportSink.class);

        new SettingsExport(runtime, build, mock(PermissionService.class), secrets).write(sink);

        ArgumentCaptor<JsonNode> written = ArgumentCaptor.forClass(JsonNode.class);
        verify(sink).json(eq("runtime.json"), written.capture());
        assertEquals(List.of("qlawkus.brand.name"), List.copyOf(written.getValue().propertyNames()));
    }
}
