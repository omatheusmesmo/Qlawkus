package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Holds the Google OAuth2 scopes computed at build time from the Google Workspace tool modules
 * present and enabled in this build, and filters any configured or requested scopes so non-present
 * modules are never requested.
 */
public final class GoogleScopes {

    public static final List<String> BASE_SCOPES = List.of("openid", "email", "profile");

    private static final String CALENDAR_SCOPE = "https://www.googleapis.com/auth/calendar";
    private static final String CALENDAR_PREFIX = "https://www.googleapis.com/auth/calendar.";
    private static final String GMAIL_PREFIX = "https://www.googleapis.com/auth/gmail.";
    private static final String GMAIL_MAIL = "https://mail.google.com/";
    private static final String DRIVE_SCOPE = "https://www.googleapis.com/auth/drive";
    private static final String DRIVE_PREFIX = "https://www.googleapis.com/auth/drive.";
    private static final String SHEETS_SCOPE = "https://www.googleapis.com/auth/spreadsheets";
    private static final String SHEETS_PREFIX = "https://www.googleapis.com/auth/spreadsheets.";
    private static final String STORAGE_PREFIX = "https://www.googleapis.com/auth/devstorage.";

    private final Set<String> presentModules;
    private final List<String> defaultScopes;

    public GoogleScopes(Set<String> presentModules, List<String> defaultScopes) {
        this.presentModules = Collections.unmodifiableSet(new LinkedHashSet<>(presentModules));
        this.defaultScopes = List.copyOf(defaultScopes);
    }

    public static GoogleScopes baseOnly() {
        return new GoogleScopes(Set.of("auth"), BASE_SCOPES);
    }

    public Set<String> presentModules() {
        return presentModules;
    }

    public List<String> defaultScopes() {
        return defaultScopes;
    }

    public String defaultScopesString() {
        return String.join(" ", defaultScopes);
    }

    /**
     * Resolves the scopes to request for a full authorization flow. When an explicit override is
     * configured, scopes owned by absent Google modules are dropped; when none is configured, the
     * build-time default scopes for present modules are returned.
     */
    public String resolveRequestedScopes(Optional<String> configuredScopes) {
        if (configuredScopes == null || configuredScopes.isEmpty() || configuredScopes.get().isBlank()) {
            return defaultScopesString();
        }
        String filtered = filterToPresentModules(configuredScopes.get());
        return filtered.isBlank() ? defaultScopesString() : filtered;
    }

    public String filterToPresentModules(String scopes) {
        if (scopes == null || scopes.isBlank()) {
            return "";
        }
        return String.join(" ", filterToPresentModules(Arrays.asList(scopes.trim().split("\\s+"))));
    }

    public List<String> filterToPresentModules(Collection<String> scopes) {
        if (scopes == null || scopes.isEmpty()) {
            return List.of();
        }
        Set<String> kept = new LinkedHashSet<>();
        for (String scope : scopes) {
            if (scope == null || scope.isBlank()) {
                continue;
            }
            String trimmed = scope.trim();
            if (isAllowedInBuild(trimmed)) {
                kept.add(trimmed);
            }
        }
        return List.copyOf(kept);
    }

    public boolean isAllowedInBuild(String scope) {
        String owner = ownerModuleOf(scope);
        return owner == null || presentModules.contains(owner);
    }

    /**
     * Returns the Google tool module name that owns a known Google Workspace scope, or {@code null}
     * for base OIDC or custom scopes.
     */
    public static String ownerModuleOf(String scope) {
        if (scope == null) {
            return null;
        }
        if (CALENDAR_SCOPE.equals(scope) || scope.startsWith(CALENDAR_PREFIX)) {
            return "calendar";
        }
        if (GMAIL_MAIL.equals(scope) || scope.startsWith(GMAIL_PREFIX)) {
            return "gmail";
        }
        if (DRIVE_SCOPE.equals(scope) || scope.startsWith(DRIVE_PREFIX)) {
            return "drive";
        }
        if (SHEETS_SCOPE.equals(scope) || scope.startsWith(SHEETS_PREFIX)) {
            return "sheets";
        }
        if (scope.startsWith(STORAGE_PREFIX)) {
            return "storage";
        }
        return null;
    }

    public static List<String> mergeScopes(String existing, Collection<String> added) {
        List<String> merged = new ArrayList<>();
        if (existing != null && !existing.isBlank()) {
            merged.addAll(Arrays.asList(existing.trim().split("\\s+")));
        }
        if (added != null) {
            merged.addAll(added);
        }
        return List.copyOf(new LinkedHashSet<>(merged));
    }
}
