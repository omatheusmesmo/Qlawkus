package dev.omatheusmesmo.qlawkus.tools.websearch.deployment;

import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ServiceProviderBuildItem;

/**
 * Integrates the optional upstream SearXNG client. In native images the Jackson DTOs are registered for
 * reflection together with the {@code @JsonNaming} strategy they declare, which Jackson instantiates.
 */
class WebSearchProcessor {
    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem("qlawkus-web-search");
    }

    @BuildStep
    ServiceProviderBuildItem httpClientFactory() {
        return ServiceProviderBuildItem.allProvidersFromClassPath("dev.langchain4j.http.client.HttpClientBuilderFactory");
    }

    @BuildStep
    ReflectiveClassBuildItem searchResponse() {
        return ReflectiveClassBuildItem.builder(
                "dev.langchain4j.community.web.search.searxng.SearXNGResponse",
                "dev.langchain4j.community.web.search.searxng.SearXNGResponse$Answer",
                "dev.langchain4j.community.web.search.searxng.SearXNGResult",
                "com.fasterxml.jackson.databind.PropertyNamingStrategies$SnakeCaseStrategy")
                .constructors().methods().fields().build();
    }
}
