package dev.omatheusmesmo.qlawkus.tool.access;

import java.util.List;

import io.quarkus.runtime.RuntimeValue;
import io.quarkus.runtime.annotations.Recorder;

/** Bridges the build-time classification to runtime: the {@link ToolAccessRegistry} bean is baked from the entries. */
@Recorder
public class ToolAccessRecorder {

    public RuntimeValue<ToolAccessRegistry> create(List<ToolAccessEntry> entries) {
        return new RuntimeValue<>(new ToolAccessRegistry(entries));
    }
}
