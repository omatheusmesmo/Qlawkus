package dev.omatheusmesmo.qlawkus.tools.google.auth;

import io.quarkus.runtime.RuntimeValue;
import io.quarkus.runtime.annotations.Recorder;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Bridges the build-time Google Workspace scope discovery to the runtime {@link GoogleScopes} bean.
 */
@Recorder
public class GoogleScopeRecorder {

    public RuntimeValue<GoogleScopes> create(List<String> presentModules, List<String> defaultScopes) {
        return new RuntimeValue<>(new GoogleScopes(new LinkedHashSet<>(presentModules), defaultScopes));
    }
}
