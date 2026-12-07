package dev.omatheusmesmo.qlawkus.tools.google.auth.deployment;

import dev.omatheusmesmo.qlawkus.tools.google.auth.CredentialVaultService;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiExecutor;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthConfig;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthDatabase;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthHeadersFilter;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthTool;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthorizationService;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthorizationUrls;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleCredential;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleInvalidGrantNotifier;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleKeystoreCredential;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthCallbackResource;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthPasteResource;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthStartResource;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthState;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthStateStore;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GooglePasteHandler;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleScopeRecorder;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleScopes;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleVaultConfig;
import dev.omatheusmesmo.qlawkus.tools.google.auth.RefreshTokenCapturedEvent;
import dev.omatheusmesmo.qlawkus.tools.google.auth.TokenResponse;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.deployment.Capabilities;
import io.quarkus.deployment.Capability;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.annotations.ExecutionTime;
import io.quarkus.deployment.annotations.Record;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageSecurityProviderBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;
import io.quarkus.deployment.builditem.nativeimage.RuntimeInitializedClassBuildItem;
import io.quarkus.logging.Log;
import io.quarkus.runtime.configuration.ConfigurationException;
import jakarta.inject.Singleton;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

class GoogleAuthProcessor {

    private static final String FEATURE = "google-auth";

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    @BuildStep
    GoogleScopeBuildItem baseScopes() {
        return new GoogleScopeBuildItem("auth", GoogleScopes.BASE_SCOPES);
    }

    @BuildStep
    @Record(ExecutionTime.STATIC_INIT)
    SyntheticBeanBuildItem googleScopes(GoogleScopeRecorder recorder, List<GoogleScopeBuildItem> scopeItems) {
        List<GoogleScopeBuildItem> sorted = new ArrayList<>(scopeItems);
        sorted.sort(Comparator.comparing(item -> "auth".equals(item.module()) ? "" : item.module()));

        Set<String> presentModules = new LinkedHashSet<>();
        Set<String> defaultScopes = new LinkedHashSet<>();
        for (GoogleScopeBuildItem item : sorted) {
            presentModules.add(item.module());
            defaultScopes.addAll(item.scopes());
        }
        List<String> moduleList = List.copyOf(presentModules);
        List<String> scopeList = List.copyOf(defaultScopes);
        Log.infof("Google OAuth default scopes for present modules %s: %s", moduleList, scopeList);

        return SyntheticBeanBuildItem.configure(GoogleScopes.class)
                .scope(Singleton.class)
                .runtimeValue(recorder.create(moduleList, scopeList))
                .unremovable()
                .done();
    }

    @BuildStep
    AdditionalBeanBuildItem registerAuthBeans() {
        return AdditionalBeanBuildItem.builder()
                .addBeanClass(GoogleAuthTool.class)
                .addBeanClass(GoogleAuthorizationUrls.class)
                .addBeanClass(GoogleOAuthCallbackResource.class)
                .addBeanClass(GoogleOAuthStartResource.class)
                .addBeanClass(GoogleOAuthPasteResource.class)
                .addBeanClass(GoogleAuthorizationService.class)
                .addBeanClass(GoogleInvalidGrantNotifier.class)
                .addBeanClass(GooglePasteHandler.class)
                .addBeanClass(GoogleAuthDatabase.class)
                .addBeanClass(GoogleOAuthStateStore.class)
                .addBeanClass(GoogleOAuthState.class)
                .addBeanClass(GoogleCredential.class)
                .addBeanClass(GoogleKeystoreCredential.class)
                .setUnremovable()
                .build();
    }

    @BuildStep
    ReflectiveClassBuildItem registerAuthReflection() {
        return ReflectiveClassBuildItem.builder(
                TokenResponse.class.getName(),
                RefreshTokenCapturedEvent.class.getName(),
                GoogleAuthConfig.class.getName(),
                GoogleCredential.class.getName(),
                GoogleOAuthState.class.getName(),
                GoogleScopes.class.getName()
        ).methods().fields().build();
    }

    @BuildStep
    AdditionalBeanBuildItem registerAuthHeadersFilter() {
        return AdditionalBeanBuildItem.builder()
                .addBeanClass(GoogleAuthHeadersFilter.class)
                .addBeanClass(GoogleApiExecutor.class)
                .setRemovable()
                .build();
    }

    @BuildStep(onlyIf = IsVaultEnabled.class)
    AdditionalBeanBuildItem registerVaultBeans(Capabilities capabilities) {
        if (capabilities.isMissing(Capability.HIBERNATE_ORM)) {
            throw new ConfigurationException(
                    "Google vault requires quarkus-hibernate-orm-panache. "
                            + "Add the extension or disable the vault with qlawkus.google.vault.enabled=false");
        }
        try {
            Class.forName("org.bouncycastle.jce.provider.BouncyCastleProvider", false,
                    Thread.currentThread().getContextClassLoader());
        } catch (ClassNotFoundException e) {
            throw new ConfigurationException(
                    "Google vault requires BouncyCastle (org.bouncycastle:bcprov-jdk18on). "
                            + "Add the dependency or disable the vault with qlawkus.google.vault.enabled=false");
        }
        return AdditionalBeanBuildItem.builder()
                .addBeanClass(CredentialVaultService.class)
                .addBeanClass(GoogleVaultConfig.class)
                .setRemovable()
                .build();
    }

    @BuildStep(onlyIf = IsVaultEnabled.class)
    ReflectiveClassBuildItem registerVaultReflection() {
        return ReflectiveClassBuildItem.builder(
                GoogleVaultConfig.class.getName()
        ).methods().fields().build();
    }

    @BuildStep(onlyIf = IsVaultEnabled.class)
    NativeImageSecurityProviderBuildItem registerBouncyCastleProvider() {
        return new NativeImageSecurityProviderBuildItem("org.bouncycastle.jce.provider.BouncyCastleProvider");
    }

    @BuildStep(onlyIf = IsVaultEnabled.class)
    RuntimeInitializedClassBuildItem initBouncyCastleAtRuntime() {
        return new RuntimeInitializedClassBuildItem("org.bouncycastle.jcajce.provider.drbg.DRBG");
    }

    @BuildStep(onlyIf = IsVaultEnabled.class)
    RuntimeInitializedClassBuildItem initBouncyCastleAsymmetricAtRuntime() {
        return new RuntimeInitializedClassBuildItem(
                "org.bouncycastle.jcajce.provider.util.AsymmetricKeyInfoConverter");
    }
}
