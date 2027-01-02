package dev.omatheusmesmo.qlawkus.specialists.deployment;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.inject.Singleton;

import dev.omatheusmesmo.qlawkus.deployment.ToolAccessScanner;
import dev.omatheusmesmo.qlawkus.specialists.CrewAdminResource;
import dev.omatheusmesmo.qlawkus.specialists.CrewApprovalRequirement;
import dev.omatheusmesmo.qlawkus.specialists.CrewBoundaryNotes;
import dev.omatheusmesmo.qlawkus.specialists.CrewTemplateAction;
import dev.omatheusmesmo.qlawkus.specialists.CrewTemplateAdminResource;
import dev.omatheusmesmo.qlawkus.specialists.CrewTemplateService;
import dev.omatheusmesmo.qlawkus.specialists.CrewTemplateStore;
import dev.omatheusmesmo.qlawkus.specialists.CrewTemplateTools;
import dev.omatheusmesmo.qlawkus.specialists.CrewToolAvailability;
import dev.omatheusmesmo.qlawkus.specialists.CrewTools;
import dev.omatheusmesmo.qlawkus.specialists.ShippedCrewTemplates;
import dev.omatheusmesmo.qlawkus.specialists.ShippedSpecialists;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistAdminResource;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistTools;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistsCrewInteraction;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistsRecorder;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistsScheduledCrewStarter;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.annotations.ExecutionTime;
import io.quarkus.deployment.annotations.Record;
import io.quarkus.deployment.builditem.ApplicationArchivesBuildItem;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;

class SpecialistsProcessor {

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem("qlawkus-specialists");
    }

    @BuildStep
    AdditionalBeanBuildItem entryPoints() {
        return AdditionalBeanBuildItem.builder().setUnremovable()
                .addBeanClasses(SpecialistAdminResource.class, SpecialistTools.class, CrewAdminResource.class,
                        CrewTools.class, CrewToolAvailability.class, CrewApprovalRequirement.class,
                        CrewTemplateStore.class, CrewTemplateService.class, CrewTemplateAction.class,
                        CrewTemplateTools.class, CrewTemplateAdminResource.class,
                        SpecialistsScheduledCrewStarter.class, SpecialistsCrewInteraction.class,
                        CrewBoundaryNotes.class)
                .build();
    }

    @BuildStep
    @Record(ExecutionTime.STATIC_INIT)
    SyntheticBeanBuildItem shippedSpecialists(SpecialistsRecorder recorder, ApplicationArchivesBuildItem archives,
            CombinedIndexBuildItem combinedIndex) {
        Map<String, ToolAccessEntry> knownTools = ToolAccessScanner.scan(combinedIndex.getIndex()).stream()
                .collect(Collectors.toMap(ToolAccessEntry::tool, Function.identity()));
        var files = new ShippedSpecialistFiles(knownTools);
        archives.getAllApplicationArchives().forEach(files::collect);
        return SyntheticBeanBuildItem.configure(ShippedSpecialists.class)
                .scope(Singleton.class)
                .runtimeValue(recorder.shipped(files.roles()))
                .done();
    }

    @BuildStep
    @Record(ExecutionTime.STATIC_INIT)
    SyntheticBeanBuildItem shippedCrewTemplates(SpecialistsRecorder recorder, ApplicationArchivesBuildItem archives) {
        var files = new ShippedCrewTemplateFiles();
        archives.getAllApplicationArchives().forEach(files::collect);
        return SyntheticBeanBuildItem.configure(ShippedCrewTemplates.class)
                .scope(Singleton.class)
                .runtimeValue(recorder.shippedTemplates(files.templates()))
                .done();
    }
}
