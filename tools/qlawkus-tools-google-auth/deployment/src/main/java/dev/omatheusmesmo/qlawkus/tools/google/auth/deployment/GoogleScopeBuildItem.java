package dev.omatheusmesmo.qlawkus.tools.google.auth.deployment;

import java.util.List;

import io.quarkus.builder.item.MultiBuildItem;

/**
 * Declares the OAuth2 scopes required by a present and enabled Google Workspace tool module.
 */
public final class GoogleScopeBuildItem extends MultiBuildItem {

    private final String module;
    private final List<String> scopes;

    public GoogleScopeBuildItem(String module, List<String> scopes) {
        this.module = module;
        this.scopes = List.copyOf(scopes);
    }

    public String module() {
        return module;
    }

    public List<String> scopes() {
        return scopes;
    }
}
