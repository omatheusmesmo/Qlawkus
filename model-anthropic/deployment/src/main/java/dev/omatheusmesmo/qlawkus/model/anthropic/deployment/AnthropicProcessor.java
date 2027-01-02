package dev.omatheusmesmo.qlawkus.model.anthropic.deployment;

import dev.omatheusmesmo.qlawkus.deployment.BareModelBuildItem;
import dev.omatheusmesmo.qlawkus.model.anthropic.AnthropicTierSource;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.nativeimage.RuntimeInitializedClassBuildItem;

class AnthropicProcessor {

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem("qlawkus-model-anthropic");
    }

    @BuildStep
    BareModelBuildItem bareAnthropicModels() {
        return new BareModelBuildItem(AnthropicTierSource.class.getName());
    }

    /**
     * The JSON mapper of the client is taken from the CDI container when its holder class is initialized, and there is no
     * container while a native image is built. quarkus-langchain4j defers its own holders this way, but not this one.
     */
    @BuildStep
    RuntimeInitializedClassBuildItem runtimeInitClientJsonMapper() {
        return new RuntimeInitializedClassBuildItem("io.quarkiverse.langchain4j.anthropic.AnthropicRestApi$ObjectMapperHolder");
    }
}
