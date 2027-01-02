package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import io.quarkus.runtime.RuntimeValue;
import io.quarkus.runtime.annotations.Recorder;

/** Bakes the shipped roles found at build time into the {@link ShippedSpecialists} bean. */
@Recorder
public class SpecialistsRecorder {

    public RuntimeValue<ShippedSpecialists> shipped(List<ShippedSpecialist> roles) {
        return new RuntimeValue<>(new ShippedSpecialists(roles));
    }

    public RuntimeValue<ShippedCrewTemplates> shippedTemplates(List<ShippedCrewTemplate> templates) {
        return new RuntimeValue<>(new ShippedCrewTemplates(templates));
    }
}
