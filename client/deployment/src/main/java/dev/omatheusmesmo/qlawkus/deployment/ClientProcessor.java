package dev.omatheusmesmo.qlawkus.deployment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Singleton;

import org.eclipse.jgit.internal.JGitText;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.AnnotationTransformation;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.RecordComponentInfo;
import org.jboss.jandex.Type;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.skills.FileSystemSkill;
import dev.langchain4j.skills.FileSystemSkillLoader;
import dev.omatheusmesmo.qlawkus.agent.LocalWrittenLanguage;
import dev.omatheusmesmo.qlawkus.agent.PromptReplyLanguageDecision;
import dev.omatheusmesmo.qlawkus.agent.QlawkusAgent;
import dev.omatheusmesmo.qlawkus.agent.ReplyLanguageResolver;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.composition.BuildTime;
import dev.omatheusmesmo.qlawkus.composition.CompositionManifest;
import dev.omatheusmesmo.qlawkus.composition.CompositionPaths;
import dev.omatheusmesmo.qlawkus.composition.Posture;
import dev.omatheusmesmo.qlawkus.config.metadata.ConfigMetadataIndex;
import dev.omatheusmesmo.qlawkus.health.CognitionReadinessCheck;
import dev.omatheusmesmo.qlawkus.health.ModelReadinessCheck;
import dev.omatheusmesmo.qlawkus.metrics.Metered;
import dev.omatheusmesmo.qlawkus.metrics.StoreMeterInterceptor;
import dev.omatheusmesmo.qlawkus.model.CompactionSummaryChatModel;
import dev.omatheusmesmo.qlawkus.model.FallbackEmbeddingModel;
import dev.omatheusmesmo.qlawkus.model.LlmKindConfigBuilder;
import dev.omatheusmesmo.qlawkus.model.OpenAiTierSource;
import dev.omatheusmesmo.qlawkus.model.PrimaryEmbedding;
import dev.omatheusmesmo.qlawkus.model.ReplyLanguageModel;
import dev.omatheusmesmo.qlawkus.ops.StartupWorkShutdownListener;
import dev.omatheusmesmo.qlawkus.session.ModelSessionSummarizer;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillsRecorder;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProviderSupplier;
import dev.omatheusmesmo.qlawkus.tool.Toolkits;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRecorder;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.shell.JobShutdownListener;
import dev.omatheusmesmo.qlawkus.tool.shell.PtyShutdownListener;
import io.quarkiverse.langchain4j.ModelName;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.arc.deployment.AnnotationsTransformerBuildItem;
import io.quarkus.arc.deployment.ExcludedTypeBuildItem;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.arc.deployment.ValidationPhaseBuildItem;
import io.quarkus.arc.deployment.ValidationPhaseBuildItem.ValidationErrorBuildItem;
import io.quarkus.arc.processor.DotNames;
import io.quarkus.arc.processor.InjectionPointInfo;
import io.quarkus.deployment.ApplicationArchive;
import io.quarkus.deployment.Capabilities;
import io.quarkus.deployment.Capability;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.annotations.ExecutionTime;
import io.quarkus.deployment.annotations.Record;
import io.quarkus.deployment.builditem.ApplicationArchivesBuildItem;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.LaunchModeBuildItem;
import io.quarkus.deployment.builditem.RunTimeConfigBuilderBuildItem;
import io.quarkus.deployment.builditem.ShutdownListenerBuildItem;
import io.quarkus.deployment.builditem.StaticInitConfigBuilderBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourceBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourceBundleBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;
import io.quarkus.deployment.builditem.nativeimage.RuntimeInitializedClassBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ServiceProviderBuildItem;
import io.quarkus.deployment.pkg.builditem.OutputTargetBuildItem;
import io.quarkus.logging.Log;
import opennlp.tools.langdetect.LanguageDetectorFactory;

class ClientProcessor {

    private static final String FEATURE = "qlawkus-client";
    private static final DotName CLAW_TOOL_ANNOTATION = DotName.createSimple(QlawTool.class.getName());
    private static final DotName TOOL_ANNOTATION = DotName.createSimple("dev.langchain4j.agent.tool.Tool");
    private static final DotName DTO_PACKAGE = DotName.createSimple("dev.omatheusmesmo.qlawkus.dto");
    private static final String LANGCHAIN4J_JSON_CODEC = "io.quarkiverse.langchain4j.QuarkusJsonCodecFactory";
    private static final String LANGCHAIN4J_JACKSON_PACKAGE = "io.quarkiverse.langchain4j.runtime.jackson.";
    private static final String BUNDLED_SKILLS_PATH = "META-INF/qlawkus-skills";
    private static final String SKILL_FILE = "SKILL.md";

    private static final Set<DotName> MODELS = Set.of(DotName.createSimple(ChatModel.class),
            DotName.createSimple(StreamingChatModel.class), DotName.createSimple(EmbeddingModel.class));
    private static final DotName MODEL_NAME = DotName.createSimple(ModelName.class);
    private static final DotName PRIMARY_EMBEDDING = DotName.createSimple(PrimaryEmbedding.class);

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    /** JGit's ignore parser loads its diagnostics bundle through NLS reflection, including invalid-pattern paths. */
    @BuildStep
    ReflectiveClassBuildItem gitIgnoreMessages() {
        return ReflectiveClassBuildItem.builder(JGitText.class).constructors().fields().build();
    }

    @BuildStep
    NativeImageResourceBundleBuildItem gitIgnoreMessageBundle() {
        return new NativeImageResourceBundleBuildItem(JGitText.class.getName());
    }

    /** The language detector reads its model and its version from the classpath, and creates the class the model names. */
    @BuildStep
    NativeImageResourceBuildItem languageDetectorModel() {
        return new NativeImageResourceBuildItem(LocalWrittenLanguage.MODEL, "opennlp/tools/util/opennlp.version");
    }

    @BuildStep
    ReflectiveClassBuildItem languageDetectorFactory() {
        return ReflectiveClassBuildItem.builder(LanguageDetectorFactory.class).constructors().build();
    }

    /**
     * Vetoes the upstream {@code @DefaultBean InMemoryChatMemoryStore} so the agent's working memory
     * always comes from a Qlawkus {@code WorkingMemoryStore}. Qlawkus ships its own
     * {@code @DefaultBean MarkdownWorkingMemoryStore} (which also implements {@code ChatMemoryStore});
     * leaving the upstream default in place would make two {@code @DefaultBean ChatMemoryStore}
     * candidates and an ambiguous resolution in the database-free build. With the upstream one
     * excluded, the markdown store is the sole default and the non-default Postgres stores
     * ({@code PgWorkingMemoryStore} / {@code HybridWorkingMemoryStore}) still override it when the
     * pgvector extension is present.
     */
    @BuildStep
    ExcludedTypeBuildItem vetoUpstreamInMemoryChatMemoryStore() {
        return new ExcludedTypeBuildItem(
                "io.quarkiverse.langchain4j.runtime.aiservice.InMemoryChatMemoryStoreProducer");
    }

    /**
     * Bundles the default persona resource so {@code MarkdownSoulStore} can seed {@code soul.md} from
     * the classpath in a native image (it reads {@code META-INF/qlawkus/default-soul.md} at runtime).
     */
    @BuildStep
    NativeImageResourceBuildItem bundledDefaultSoul() {
        return new NativeImageResourceBuildItem("META-INF/qlawkus/default-soul.md");
    }

    /**
     * Bundles the app's composition manifest so {@code CompositionAdminService} can read the active
     * {@code agent.yml} from the classpath in a native image (the admin endpoint exposes it).
     */
    @BuildStep
    NativeImageResourceBuildItem bundledCompositionManifest() {
        return new NativeImageResourceBuildItem(CompositionPaths.DEFAULT_MANIFEST);
    }

    /**
     * Bundles the default brand avatar so the chat adapters can read it from the classpath in a native image.
     */
    @BuildStep
    NativeImageResourceBuildItem bundledBrandAvatar() {
        return new NativeImageResourceBuildItem(BrandTokens.BUNDLED_AVATAR);
    }

    @BuildStep
    NativeImageResourceBuildItem bundledConfigMetadata() {
        return new NativeImageResourceBuildItem(ConfigMetadataIndex.resourcePaths());
    }

    /**
     * Discovers SKILL.md files bundled on the classpath (META-INF/qlawkus-skills) at build time,
     * parses their frontmatter, and bakes them into the BundledSkills bean via a recorder. No
     * classpath scanning or file reads happen at runtime.
     */
    @BuildStep
    @Record(ExecutionTime.STATIC_INIT)
    SyntheticBeanBuildItem bundledSkills(SkillsRecorder recorder, ApplicationArchivesBuildItem archives) {
        List<Skill> skills = skillsIn(archives.getAllApplicationArchives());
        Log.infof("Bundled skills discovered at build time: %d", skills.size());

        return SyntheticBeanBuildItem.configure(BundledSkills.class)
                .scope(Singleton.class)
                .runtimeValue(recorder.create(skills.stream().map(Skill::name).toList(),
                        skills.stream().map(Skill::description).toList(), skills.stream().map(Skill::body).toList()))
                .unremovable()
                .done();
    }

    /** Reads the mounted roots: {@code getResolvedPaths()} names the file of a jar and shows nothing in it. */
    static List<Skill> skillsIn(Collection<ApplicationArchive> archives) {
        List<Skill> skills = new ArrayList<>();
        for (ApplicationArchive archive : archives) {
            for (Path root : archive.getRootDirectories()) {
                Path dir = root.resolve(BUNDLED_SKILLS_PATH);
                if (!Files.isDirectory(dir)) {
                    continue;
                }
                try (Stream<Path> walk = Files.walk(dir)) {
                    walk.filter(path -> path.getFileName().toString().equals(SKILL_FILE))
                            .forEach(path -> readBundledSkill(path).ifPresent(skills::add));
                } catch (IOException e) {
                    Log.warnf(e, "Failed to scan bundled skills under %s", dir);
                }
            }
        }
        return skills;
    }

    private static Optional<Skill> readBundledSkill(Path file) {
        try {
            FileSystemSkill parsed = FileSystemSkillLoader.loadSkill(file.getParent());
            String name = (parsed.name() == null || parsed.name().isBlank())
                    ? file.getParent().getFileName().toString()
                    : parsed.name();
            return Optional.of(new Skill(name, parsed.description() == null ? "" : parsed.description(),
                    parsed.content()));
        } catch (RuntimeException e) {
            Log.warnf(e, "Failed to read bundled skill %s", file);
            return Optional.empty();
        }
    }

    /**
     * {@code ActiveMemoryAugmentor} holds a static {@code ContentInjector} whose prompt template is
     * not native-image safe to construct at image build time. Initialize the class at runtime so its
     * static initializer runs in the running image instead of failing the build.
     */
    @BuildStep
    RuntimeInitializedClassBuildItem runtimeInitActiveMemoryAugmentor() {
        return new RuntimeInitializedClassBuildItem(
                "dev.omatheusmesmo.qlawkus.cognition.ActiveMemoryAugmentor");
    }

    /**
     * {@code SpiAccess$Holder} resolves the fault-tolerance SPI through {@code ServiceLoader} and
     * keeps only an implementation whose {@code applies()} returns true. The CDI implementation
     * answers that by calling {@code CDI.current()}, so the lookup can only succeed once a container
     * is running. Initializing the holder at image build time fails with "could not find
     * implementation" instead, and whether the analysis reaches it that way varies from build to
     * build, which surfaces as an intermittently red native build rather than a reproducible one.
     *
     * <p>
     * The annotation-driven path never touches it: only the programmatic {@code TypedGuard} built
     * by {@code PrimaryChatGuard} and {@code EmbeddingGuard} calls {@code SpiAccess.get()}, so the
     * registration belongs to the module owning those guards.
     */
    @BuildStep
    RuntimeInitializedClassBuildItem runtimeInitFaultToleranceSpi() {
        return new RuntimeInitializedClassBuildItem(
                "io.smallrye.faulttolerance.api.SpiAccess$Holder");
    }

    /**
     * Deferring the holder to runtime also moves its {@code ServiceLoader} lookup there, and the
     * native image resolves services only from explicit registrations. Register the SPI so the
     * lookup finds the CDI implementation in the running image.
     */
    @BuildStep
    ServiceProviderBuildItem registerFaultToleranceSpiProvider() {
        return ServiceProviderBuildItem.allProvidersFromClassPath(
                "io.smallrye.faulttolerance.api.Spi");
    }

    @BuildStep
    List<BareModelBuildItem> beansThatMayTakeABareModel() {
        return List.of(new BareModelBuildItem(OpenAiTierSource.class.getName()),
                new BareModelBuildItem(ModelSessionSummarizer.class.getName()),
                new BareModelBuildItem(FallbackEmbeddingModel.class.getName()));
    }

    /**
     * Each of these classes of the age library keeps a static {@code SecureRandom}. One made at image build time would
     * carry its seed inside the image, so the native build refuses it.
     */
    @BuildStep
    void runtimeInitArchiveCipherRandom(BuildProducer<RuntimeInitializedClassBuildItem> classes) {
        Stream.of("com.exceptionfactory.jagged.FileKey",
                "com.exceptionfactory.jagged.scrypt.ScryptRecipientStanzaWriter",
                "com.exceptionfactory.jagged.framework.crypto.PayloadNonceKey")
                .map(RuntimeInitializedClassBuildItem::new)
                .forEach(classes::produce);
    }

    /**
     * Refuses a bean that takes a model tier straight from the provider: with {@code qlawkus.redaction} on, it would send
     * the values as they are. Tests are left out: they are beans too, and one that talks to a provider directly is right
     * to.
     */
    @BuildStep
    void requireModelTiers(ValidationPhaseBuildItem validation, LaunchModeBuildItem launch,
            List<BareModelBuildItem> declared, BuildProducer<ValidationErrorBuildItem> errors) {
        if (launch.isTest()) {
            return;
        }
        Set<String> allowed = declared.stream().map(BareModelBuildItem::beanClass).collect(Collectors.toSet());
        for (InjectionPointInfo point : validation.getContext().getInjectionPoints()) {
            if (MODELS.contains(point.getRequiredType().name()) && takesABareModel(point, allowed)) {
                errors.produce(new ValidationErrorBuildItem(new IllegalStateException(point.getTargetInfo()
                        + " takes a model tier straight from the provider, so qlawkus.redaction would not reach it. Use "
                        + "@ModelTier for a chat model, and EmbeddingModel with no qualifier for embeddings.")));
            }
        }
    }

    private static boolean takesABareModel(InjectionPointInfo point, Set<String> allowed) {
        String beanClass = point.getTargetBean()
                .map(bean -> bean.isClassBean() ? bean : bean.getDeclaringBean())
                .map(bean -> bean.getBeanClass().toString())
                .orElse("");
        return refusesModel(point.getRequiredQualifiers().stream().map(AnnotationInstance::name).toList(), beanClass,
                allowed);
    }

    static boolean refusesModel(List<DotName> qualifiers, String beanClass, Set<String> allowed) {
        return (qualifiers.contains(MODEL_NAME) || qualifiers.contains(PRIMARY_EMBEDDING)) && !allowed.contains(beanClass);
    }

    /**
     * Registers the PTY drain with the platform's shutdown sequence rather than as a CDI observer.
     * A {@code ShutdownListener} gets an ordered phase and an acknowledgement callback that Quarkus
     * waits on, bounded by {@code quarkus.shutdown.timeout}; a {@code @Observes ShutdownEvent} would
     * have to grow its own timeout, and every subsystem would grow a different one.
     */
    @BuildStep
    ShutdownListenerBuildItem drainPtySessionsOnShutdown() {
        return new ShutdownListenerBuildItem(new PtyShutdownListener());
    }

    /**
     * Registers the stop of the background jobs with the same shutdown sequence as the PTY drain, so a job does not
     * outlive the process that started it.
     */
    @BuildStep
    ShutdownListenerBuildItem stopBackgroundJobsOnShutdown() {
        return new ShutdownListenerBuildItem(new JobShutdownListener());
    }

    /** Ends the startup work that still runs in the background, before what it uses is closed. */
    @BuildStep
    ShutdownListenerBuildItem endStartupWorkOnShutdown() {
        return new ShutdownListenerBuildItem(new StartupWorkShutdownListener());
    }

    /**
     * The store SPIs whose implementations are measured. Listed rather than pattern-matched so that
     * adding telemetry to a new SPI is a deliberate edit, not an accident of naming.
     */
    private static final List<DotName> STORE_SPIS = List.of(
            DotName.createSimple("dev.omatheusmesmo.qlawkus.store.FactStore"),
            DotName.createSimple("dev.omatheusmesmo.qlawkus.store.SoulStore"),
            DotName.createSimple("dev.omatheusmesmo.qlawkus.store.UserProfileStore"),
            DotName.createSimple("dev.omatheusmesmo.qlawkus.store.EpisodicStore"),
            DotName.createSimple("dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore"),
            DotName.createSimple("dev.omatheusmesmo.qlawkus.skill.SkillStore"));

    /**
     * Applies {@link Metered} to every store implementation found in the index, whichever module it
     * ships in, so the pgvector backends are covered without the pgvector extension knowing about
     * telemetry. Annotating by hand would mean a new backend silently reporting nothing.
     */
    @BuildStep
    void meterCognitionStores(CombinedIndexBuildItem combinedIndex,
            BuildProducer<AnnotationsTransformerBuildItem> transformers,
            BuildProducer<AdditionalBeanBuildItem> beans) {
        beans.produce(new AdditionalBeanBuildItem(Metered.class, StoreMeterInterceptor.class));

        Set<DotName> implementations = new HashSet<>();
        for (DotName spi : STORE_SPIS) {
            for (ClassInfo implementation : combinedIndex.getIndex().getAllKnownImplementors(spi)) {
                implementations.add(implementation.name());
            }
        }
        Log.debugf("Metering %d cognition store implementations", implementations.size());

        transformers.produce(new AnnotationsTransformerBuildItem(AnnotationTransformation.forClasses()
                .whenClass(clazz -> implementations.contains(clazz.name()))
                .transform(context -> context.add(Metered.class))));
    }

    /**
     * langchain4j-agentic validates a declarative agent by reflecting on its interface for the {@code @Agent}
     * method and the supplier statics, which a native image answers only for registered types.
     */
    @BuildStep
    ReflectiveClassBuildItem registerQlawkusAgentForReflection() {
        return ReflectiveClassBuildItem.builder(QlawkusAgent.class).methods().build();
    }

    @BuildStep
    ReflectiveClassBuildItem registerSkillModelForReflection() {
        return ReflectiveClassBuildItem.builder(
                "dev.omatheusmesmo.qlawkus.skill.Skill",
                "dev.omatheusmesmo.qlawkus.skill.SkillSummary",
                "dev.omatheusmesmo.qlawkus.skill.SkillInfo",
                "dev.omatheusmesmo.qlawkus.cognition.SkillLifecycleJob$Swept")
                .methods()
                .fields()
                .build();
    }

    /**
     * quarkus-langchain4j reads the polymorphic type of a chat message and of its content from annotations on
     * private mixin classes, and registers only some of them. A native image drops the annotations of a class
     * that is not registered, so a stored message came back with "missing type id property 'type'".
     */
    @BuildStep
    ReflectiveClassBuildItem registerLangChain4jJsonMixinsForReflection(CombinedIndexBuildItem combinedIndex) {
        List<String> classNames = new ArrayList<>();
        for (ClassInfo classInfo : combinedIndex.getIndex().getKnownClasses()) {
            String name = classInfo.name().toString();
            if (name.startsWith(LANGCHAIN4J_JSON_CODEC + "$") || name.startsWith(LANGCHAIN4J_JACKSON_PACKAGE)) {
                classNames.add(name);
            }
        }

        return ReflectiveClassBuildItem.builder(classNames)
                .constructors()
                .methods()
                .fields()
                .build();
    }

    /**
     * composition-model is Quarkus-free, so it cannot annotate its own types. Jackson 3 reads record components
     * and the {@code Posture} creator reflectively, which a native image only allows for registered types.
     */
    @BuildStep
    ReflectiveClassBuildItem registerCompositionModelForReflection() {
        return ReflectiveClassBuildItem.builder(CompositionManifest.class, BuildTime.class, Posture.class)
                .constructors()
                .methods()
                .fields()
                .build();
    }

    @BuildStep
    void registerLlmKindConfigSource(BuildProducer<StaticInitConfigBuilderBuildItem> staticInit,
            BuildProducer<RunTimeConfigBuilderBuildItem> runTime) {
        staticInit.produce(new StaticInitConfigBuilderBuildItem(LlmKindConfigBuilder.class.getName()));
        runTime.produce(new RunTimeConfigBuilderBuildItem(LlmKindConfigBuilder.class.getName()));
    }

    @BuildStep
    AdditionalBeanBuildItem registerQlawToolInfrastructure() {
        return AdditionalBeanBuildItem.builder()
                .addBeanClass(QlawToolProvider.class)
                .addBeanClass(Toolkits.class)
                .addBeanClass(ReplyLanguageResolver.class)
                .addBeanClass(PromptReplyLanguageDecision.class)
                .addBeanClass(LocalWrittenLanguage.class)
                .addBeanClass(ReplyLanguageModel.class)
                .addBeanClass(CompactionSummaryChatModel.class)
                .addBeanClass(QlawToolProviderSupplier.class)
                .setUnremovable()
                .build();
    }

    /**
     * Registers the readiness checks, but only for a distribution that pulled in SmallRye Health.
     * The checks carry {@code @Readiness} without a scope annotation so nothing discovers them on
     * their own: without the capability the classes stay unreferenced and are never loaded, which is
     * what lets {@code client} depend on the health API optionally.
     */
    @BuildStep
    void registerHealthChecks(Capabilities capabilities, BuildProducer<AdditionalBeanBuildItem> beans) {
        if (!capabilities.isPresent(Capability.SMALLRYE_HEALTH)) {
            return;
        }
        beans.produce(AdditionalBeanBuildItem.builder()
                .addBeanClass(CognitionReadinessCheck.class)
                .addBeanClass(ModelReadinessCheck.class)
                .setDefaultScope(DotNames.APPLICATION_SCOPED)
                .setUnremovable()
                .build());
    }

    /**
     * A tool that declares no scope is a singleton: the catalog is built on every turn, and a dependent bean would be
     * created again each time.
     */
    @BuildStep
    List<AdditionalBeanBuildItem> registerQlawTools(CombinedIndexBuildItem combinedIndex) {
        Collection<AnnotationInstance> annotations = combinedIndex.getIndex().getAnnotations(CLAW_TOOL_ANNOTATION);

        List<AdditionalBeanBuildItem> items = new ArrayList<>();
        for (AnnotationInstance annotation : annotations) {
            if (annotation.target().kind() != AnnotationTarget.Kind.CLASS) {
                continue;
            }
            String className = annotation.target().asClass().name().toString();
            items.add(AdditionalBeanBuildItem.builder().addBeanClass(className).setUnremovable()
                    .setDefaultScope(DotNames.SINGLETON).build());
        }
        return items;
    }

    /**
     * Classifies every {@code @Tool} of every {@code @QlawTool} bean and AI service (see {@link ToolAccessScanner}),
     * writes the report next to the build output, logs how many tools landed in each class, and bakes
     * the result into the {@link ToolAccessRegistry} bean.
     */
    @BuildStep
    @Record(ExecutionTime.STATIC_INIT)
    SyntheticBeanBuildItem toolAccess(ToolAccessRecorder recorder, CombinedIndexBuildItem combinedIndex,
            OutputTargetBuildItem output) {
        List<ToolAccessEntry> entries = ToolAccessScanner.scan(combinedIndex.getIndex());
        Path report = ToolAccessReport.write(output.getOutputDirectory(), entries);
        Map<AccessClass, Long> perClass = entries.stream()
                .collect(Collectors.groupingBy(ToolAccessEntry::accessClass, TreeMap::new, Collectors.counting()));
        long fallbacks = entries.stream().filter(entry -> entry.source() == AccessSource.FALLBACK).count();
        Log.infof("Tool access classes: %d tools %s, %d without a recognised verb (report: %s)", entries.size(),
                perClass, fallbacks, report);
        entries.forEach(entry -> Log.debugf("Tool access: %s %s (%s) from %s", entry.tool(), entry.accessClass(),
                entry.source(), entry.origin()));

        return SyntheticBeanBuildItem.configure(ToolAccessRegistry.class)
                .scope(Singleton.class)
                .runtimeValue(recorder.create(entries))
                .unremovable()
                .done();
    }

    @BuildStep
    ReflectiveClassBuildItem registerQlawToolsForReflection(CombinedIndexBuildItem combinedIndex) {
        Collection<AnnotationInstance> annotations = combinedIndex.getIndex().getAnnotations(CLAW_TOOL_ANNOTATION);

        List<String> classNames = new ArrayList<>();
        for (AnnotationInstance annotation : annotations) {
            if (annotation.target().kind() != AnnotationTarget.Kind.CLASS) {
                continue;
            }
            classNames.add(annotation.target().asClass().name().toString());
        }

        return ReflectiveClassBuildItem.builder(classNames)
                .methods()
                .fields()
                .build();
    }

    /**
     * Registers what each {@code @Tool} method of a {@code @QlawTool} bean returns, with its type arguments and
     * the records it holds, so Jackson can serialize the result in a native image wherever the type lives.
     * Types outside the index (the JDK, libraries) are left to their own registration.
     */
    @BuildStep
    ReflectiveClassBuildItem registerToolResultsForReflection(CombinedIndexBuildItem combinedIndex) {
        IndexView index = combinedIndex.getIndex();
        Deque<Type> pending = new ArrayDeque<>();
        for (AnnotationInstance tool : index.getAnnotations(TOOL_ANNOTATION)) {
            if (tool.target().kind() == AnnotationTarget.Kind.METHOD
                    && tool.target().asMethod().declaringClass().hasDeclaredAnnotation(CLAW_TOOL_ANNOTATION)) {
                pending.add(tool.target().asMethod().returnType());
            }
        }
        Set<String> classNames = new TreeSet<>();
        while (!pending.isEmpty()) {
            Type type = pending.pop();
            switch (type.kind()) {
                case ARRAY -> pending.add(type.asArrayType().elementType());
                case PARAMETERIZED_TYPE -> {
                    pending.addAll(type.asParameterizedType().arguments());
                    registerIndexed(index, type.name(), classNames, pending);
                }
                case CLASS -> registerIndexed(index, type.name(), classNames, pending);
                default -> {
                }
            }
        }
        return ReflectiveClassBuildItem.builder(classNames.toArray(String[]::new)).methods().fields().build();
    }

    private static void registerIndexed(IndexView index, DotName name, Set<String> classNames, Deque<Type> pending) {
        ClassInfo info = index.getClassByName(name);
        if (info == null || !classNames.add(name.toString())) {
            return;
        }
        for (RecordComponentInfo component : info.recordComponents()) {
            pending.add(component.type());
        }
    }

    @BuildStep
    ReflectiveClassBuildItem registerDtosForReflection(CombinedIndexBuildItem combinedIndex) {
        Collection<ClassInfo> dtoClasses = combinedIndex.getIndex()
                .getKnownDirectSubclasses(DotName.createSimple("java.lang.Record"));

        List<String> classNames = new ArrayList<>();
        for (ClassInfo classInfo : dtoClasses) {
            if (classInfo.name().packagePrefix().equals(DTO_PACKAGE.toString())) {
                classNames.add(classInfo.name().toString());
            }
        }

        return ReflectiveClassBuildItem.builder(classNames)
                .methods()
                .fields()
                .build();
    }
}
