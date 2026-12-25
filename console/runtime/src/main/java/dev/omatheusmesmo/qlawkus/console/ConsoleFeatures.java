package dev.omatheusmesmo.qlawkus.console;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import dev.omatheusmesmo.qlawkus.artifact.ArtifactLibrary;
import dev.omatheusmesmo.qlawkus.config.metadata.ConfigMetadataIndex;

/** Optional pages follow installed capabilities without importing their extensions. */
@Named("consoleFeatures")
@ApplicationScoped
public class ConsoleFeatures {
    private final ConfigMetadataIndex metadata;
    private final Instance<ArtifactLibrary> artifacts;

    @Inject
    public ConsoleFeatures(ConfigMetadataIndex metadata, Instance<ArtifactLibrary> artifacts) {
        this.metadata = metadata;
        this.artifacts = artifacts;
    }

    public boolean isArtifacts() {
        return artifacts.isResolvable();
    }

    public boolean isMcp() {
        return metadata.roots().stream().anyMatch(root -> root.prefix().equals("qlawkus.mcp"));
    }

    public boolean isSpecialists() {
        return metadata.roots().stream().anyMatch(root -> root.prefix().equals("qlawkus.specialists"));
    }
}
