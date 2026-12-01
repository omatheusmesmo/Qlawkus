package dev.omatheusmesmo.qlawkus.console.crews.deployment;

import dev.omatheusmesmo.qlawkus.console.crews.CrewsConsoleFeature;
import dev.omatheusmesmo.qlawkus.console.crews.CrewsConsoleResource;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;

/**
 * Build steps for the optional {@code qlawkus-console-crews} extension. Its page and feature bean live in a
 * runtime jar that is not a CDI bean archive on its own, so they are registered here, the same way the console
 * registers its own.
 */
class ConsoleCrewsProcessor {

    private static final String FEATURE = "qlawkus-console-crews";

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    @BuildStep
    AdditionalBeanBuildItem crewsBeans() {
        return AdditionalBeanBuildItem.builder()
                .addBeanClasses(CrewsConsoleResource.class, CrewsConsoleFeature.class)
                .setUnremovable()
                .build();
    }
}
