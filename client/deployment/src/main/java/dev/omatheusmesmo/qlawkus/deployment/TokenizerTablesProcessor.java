package dev.omatheusmesmo.qlawkus.deployment;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;

import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.RemovedResourceBuildItem;
import io.quarkus.deployment.pkg.builditem.CurateOutcomeBuildItem;
import io.quarkus.maven.dependency.ResolvedDependency;

/**
 * Leaves the token tables of jtokkit out of the package when nothing reads them. LangChain4j's OpenAI module
 * brings the library for {@code OpenAiTokenCountEstimator}, and its Quarkus extension bundles the four tables,
 * 6.6 MB, in every native image. The agent never counts tokens with it.
 *
 * <p>
 * An application whose own classes use the estimator or the library keeps the tables.
 */
class TokenizerTablesProcessor {

    private static final String GROUP_ID = "com.knuddels";
    private static final String ARTIFACT_ID = "jtokkit";
    private static final List<DotName> READERS = List.of(
            DotName.createSimple("dev.langchain4j.model.openai.OpenAiTokenCountEstimator"),
            DotName.createSimple("com.knuddels.jtokkit.Encodings"));

    @BuildStep
    void removeUnusedTables(CombinedIndexBuildItem index, CurateOutcomeBuildItem application,
            BuildProducer<RemovedResourceBuildItem> removed) {
        if (!unused(index.getIndex())) {
            return;
        }
        for (ResolvedDependency dependency : application.getApplicationModel().getRuntimeDependencies()) {
            if (GROUP_ID.equals(dependency.getGroupId()) && ARTIFACT_ID.equals(dependency.getArtifactId())) {
                removed.produce(new RemovedResourceBuildItem(dependency.getKey(), tables(dependency)));
            }
        }
    }

    static boolean unused(IndexView index) {
        return READERS.stream()
                .flatMap(reader -> index.getKnownUsers(reader).stream())
                .map(user -> user.name())
                .allMatch(READERS::contains);
    }

    static Set<String> tables(ResolvedDependency library) {
        Set<String> tables = new HashSet<>();
        library.getContentTree().walk(visit -> {
            String path = visit.getRelativePath("/");
            if (path.endsWith(".tiktoken")) {
                tables.add(path);
            }
        });
        return tables;
    }
}
