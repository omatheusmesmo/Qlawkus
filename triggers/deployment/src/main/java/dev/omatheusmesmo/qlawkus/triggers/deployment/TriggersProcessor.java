package dev.omatheusmesmo.qlawkus.triggers.deployment;

import dev.omatheusmesmo.qlawkus.triggers.TriggerAccepted;
import dev.omatheusmesmo.qlawkus.triggers.TriggerResource;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;

class TriggersProcessor {

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem("qlawkus-triggers");
    }

    @BuildStep
    AdditionalBeanBuildItem entryPoints() {
        return AdditionalBeanBuildItem.builder().setUnremovable().addBeanClasses(TriggerResource.class).build();
    }

    /** Jackson writes the body of a 202 from the record, which a native image has to know reflectively. */
    @BuildStep
    ReflectiveClassBuildItem acceptedForReflection() {
        return ReflectiveClassBuildItem.builder(TriggerAccepted.class).constructors().methods().fields().build();
    }
}
