package dev.omatheusmesmo.qlawkus.tools.google.auth.deployment;

import dev.omatheusmesmo.qlawkus.tools.google.auth.CredentialVaultService;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiExecutor;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthHeadersFilter;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthTool;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthorizationService;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthorizationUrls;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleCredential;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthCallbackResource;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthStartResource;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthState;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthDatabase;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthPasteResource;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthStateStore;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GooglePasteHandler;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleVaultConfig;
import dev.omatheusmesmo.qlawkus.tools.google.auth.TokenResponse;
import dev.omatheusmesmo.qlawkus.tools.google.auth.RefreshTokenCapturedEvent;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleAuthConfig;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.deployment.Capabilities;
import io.quarkus.deployment.Capability;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageSecurityProviderBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;
import io.quarkus.deployment.builditem.nativeimage.RuntimeInitializedClassBuildItem;
import io.quarkus.runtime.configuration.ConfigurationException;

class GoogleAuthProcessor {

    private static final String FEATURE = "google-auth";

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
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
            .addBeanClass(GooglePasteHandler.class)
            .addBeanClass(GoogleAuthDatabase.class)
            .addBeanClass(GoogleOAuthStateStore.class)
            .addBeanClass(GoogleOAuthState.class)
            .addBeanClass(GoogleCredential.class)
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
        GoogleOAuthState.class.getName()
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
