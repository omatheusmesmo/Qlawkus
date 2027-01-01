package dev.omatheusmesmo.qlawkus.console.deployment;

import java.util.List;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;

import dev.omatheusmesmo.qlawkus.console.ConsoleAutonomy;
import dev.omatheusmesmo.qlawkus.console.ConsoleFeatures;
import dev.omatheusmesmo.qlawkus.console.ConsoleNavigation;
import dev.omatheusmesmo.qlawkus.console.ConsoleResource;
import dev.omatheusmesmo.qlawkus.console.ConsoleStatus;
import dev.omatheusmesmo.qlawkus.console.auth.ConsoleAuthFilter;
import dev.omatheusmesmo.qlawkus.console.auth.ConsoleFormSecurity;
import dev.omatheusmesmo.qlawkus.console.auth.ConsoleSessionStore;
import dev.omatheusmesmo.qlawkus.console.auth.LoginResource;
import dev.omatheusmesmo.qlawkus.console.management.ActivityConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.ApprovalsConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.ArtifactsConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.ChangesConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.ChatConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.CognitionConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.ConfigConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.ConversationsConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.DiagnosticsConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.FirstTasks;
import dev.omatheusmesmo.qlawkus.console.management.FirstTasksConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.McpConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.MemoryConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.OverviewConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.ReadinessSource;
import dev.omatheusmesmo.qlawkus.console.management.ScheduleConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.SessionsConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.SkillsConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.SpecialistsConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.TerminalsConsoleResource;
import dev.omatheusmesmo.qlawkus.console.management.WaitingConsoleResource;
import dev.omatheusmesmo.qlawkus.console.onboarding.FirstRunRedirect;
import dev.omatheusmesmo.qlawkus.console.onboarding.FirstRunResource;
import dev.omatheusmesmo.qlawkus.console.onboarding.OnboardingResource;
import dev.omatheusmesmo.qlawkus.console.onboarding.SetupState;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.arc.deployment.ExcludedTypeBuildItem;
import io.quarkus.deployment.Capabilities;
import io.quarkus.deployment.Capability;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourceBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;
import io.quarkus.qute.TemplateData;
import io.quarkus.qute.deployment.TemplateDataBuildItem;
import io.quarkus.vertx.http.runtime.VertxHttpBuildTimeConfig;

/**
 * Build steps for the optional {@code qlawkus-console} extension: the server-rendered admin UI.
 *
 * <p>
 * The console's beans live in this extension's runtime jar, which is not a CDI bean archive by
 * default, so they are registered explicitly here. {@link ConsoleResource} is the JAX-RS endpoint
 * and {@link ConsoleStatus} the data it renders; both are made unremovable so ArC keeps them even
 * though nothing else in the app references them directly.
 */
class ConsoleProcessor {

    private static final String FEATURE = "qlawkus-console";

    private static final String CONSOLE_PACKAGE = "dev.omatheusmesmo.qlawkus.console.";
    private static final String SKILL_HUB_CAPABILITY = "dev.omatheusmesmo.qlawkus.skill-hub";
    private static final String[] SKILL_HUB_PAGE_CLASSES = {
            "dev.omatheusmesmo.qlawkus.console.skillhub.SkillInstallPage",
            "dev.omatheusmesmo.qlawkus.console.skillhub.SkillHubConsoleFeature"
    };
    private static final String SPECIALISTS_CAPABILITY = "dev.omatheusmesmo.qlawkus.specialists";
    private static final String[] CREWS_PAGE_CLASSES = {
            "dev.omatheusmesmo.qlawkus.console.crews.CrewsPage",
            "dev.omatheusmesmo.qlawkus.console.crews.CrewsConsoleFeature"
    };

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    @BuildStep
    NativeImageResourceBuildItem bundledCatalogs() {
        return new NativeImageResourceBuildItem("META-INF/qlawkus/schedule-templates.json",
                "META-INF/qlawkus/first-tasks.json");
    }

    @BuildStep
    AdditionalBeanBuildItem consoleBeans() {
        return AdditionalBeanBuildItem.builder()
                .addBeanClasses(ConsoleResource.class, ConsoleStatus.class, SetupState.class,
                        FirstRunRedirect.class, FirstRunResource.class,
                        OnboardingResource.class, MemoryConsoleResource.class, ConversationsConsoleResource.class,
                        SkillsConsoleResource.class,
                        ActivityConsoleResource.class, ApprovalsConsoleResource.class,
                        CognitionConsoleResource.class, ConfigConsoleResource.class, DiagnosticsConsoleResource.class,
                        ScheduleConsoleResource.class,
                        ChatConsoleResource.class, SessionsConsoleResource.class, ConsoleNavigation.class,
                        ConsoleAutonomy.class, ConsoleFeatures.class, McpConsoleResource.class,
                        ArtifactsConsoleResource.class, SpecialistsConsoleResource.class,
                        TerminalsConsoleResource.class,
                        OverviewConsoleResource.class, FirstTasks.class, FirstTasksConsoleResource.class,
                        WaitingConsoleResource.class, ChangesConsoleResource.class)
                .setUnremovable()
                .build();
    }

    @BuildStep
    AdditionalBeanBuildItem formAuthBeans(Capabilities capabilities, VertxHttpBuildTimeConfig httpConfig) {
        if (capabilities.isPresent(Capability.OIDC) || !httpConfig.auth().form()) {
            return null;
        }
        return AdditionalBeanBuildItem.builder()
                .addBeanClasses(ConsoleFormSecurity.class, ConsoleAuthFilter.class,
                        ConsoleSessionStore.class, LoginResource.class)
                .setUnremovable()
                .build();
    }

    @BuildStep
    AdditionalBeanBuildItem readinessSource(Capabilities capabilities) {
        if (!capabilities.isPresent(Capability.SMALLRYE_HEALTH)) {
            return null;
        }
        return AdditionalBeanBuildItem.builder()
                .addBeanClass(ReadinessSource.class)
                .setUnremovable()
                .build();
    }

    @BuildStep
    void skillHubPage(Capabilities capabilities, BuildProducer<AdditionalBeanBuildItem> beans,
            BuildProducer<ExcludedTypeBuildItem> excluded) {
        gatePage(capabilities, SKILL_HUB_CAPABILITY, SKILL_HUB_PAGE_CLASSES, beans, excluded);
    }

    @BuildStep
    void crewsPage(Capabilities capabilities, BuildProducer<AdditionalBeanBuildItem> beans,
            BuildProducer<ExcludedTypeBuildItem> excluded) {
        gatePage(capabilities, SPECIALISTS_CAPABILITY, CREWS_PAGE_CLASSES, beans, excluded);
    }

    private static void gatePage(Capabilities capabilities, String capability, String[] classes,
            BuildProducer<AdditionalBeanBuildItem> beans, BuildProducer<ExcludedTypeBuildItem> excluded) {
        if (capabilities.isPresent(capability)) {
            beans.produce(AdditionalBeanBuildItem.builder()
                    .addBeanClasses(classes)
                    .setUnremovable()
                    .build());
            return;
        }
        for (String type : classes) {
            excluded.produce(new ExcludedTypeBuildItem(type));
        }
    }

    @BuildStep
    ReflectiveClassBuildItem skillSummaryForReflection() {
        return ReflectiveClassBuildItem.builder(SkillSummary.class.getName())
                .methods()
                .build();
    }

    /**
     * A template reads a record through reflection in a JVM, but a native image has none, so the page
     * answers 500 unless Qute generated a value resolver for the type. Asking for one per console
     * record, instead of annotating each view, means a view added later cannot be forgotten.
     */
    @BuildStep
    void consoleRecordResolvers(CombinedIndexBuildItem index, BuildProducer<TemplateDataBuildItem> templateData) {
        DotName marker = DotName.createSimple(TemplateData.class);
        for (ClassInfo type : index.getIndex().getKnownClasses()) {
            if (type.isRecord() && type.name().toString().startsWith(CONSOLE_PACKAGE) && !type.hasDeclaredAnnotation(marker)) {
                templateData.produce(new TemplateDataBuildItem(AnnotationInstance.create(marker, type, List.of()), type));
            }
        }
    }
}
