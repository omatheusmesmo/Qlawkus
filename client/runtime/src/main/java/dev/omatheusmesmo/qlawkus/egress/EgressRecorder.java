package dev.omatheusmesmo.qlawkus.egress;

import java.util.Map;

import io.quarkus.runtime.RuntimeValue;
import io.quarkus.runtime.annotations.Recorder;

/** Hands the REST clients the build found to the running agent. */
@Recorder
public class EgressRecorder {

    public RuntimeValue<FixedRestClients> restClients(Map<String, String> declared) {
        return new RuntimeValue<>(new FixedRestClients(declared));
    }
}
