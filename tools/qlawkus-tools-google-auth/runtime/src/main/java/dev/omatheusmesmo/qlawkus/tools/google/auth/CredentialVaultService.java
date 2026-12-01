package dev.omatheusmesmo.qlawkus.tools.google.auth;

import dev.omatheusmesmo.qlawkus.logging.Problems;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduler;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.rest.client.inject.RestClient;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

@ApplicationScoped
public class CredentialVaultService {

    @Inject
    GoogleVaultConfig vaultConfig;

    @Inject
    GoogleAuthConfig authConfig;

    @Inject
    @RestClient
    GoogleDeviceFlowClient deviceFlowClient;

    @Inject
    Scheduler scheduler;

    @Inject
    GoogleAuthDatabase database;

    private volatile AesEncryptor encryptor;
    private volatile MemoryCredential memoryStore;
    private volatile boolean renewalScheduled;
    private volatile boolean vaultRenewalFailing;
    private final AtomicBoolean undecryptableReported = new AtomicBoolean();

    boolean useVault() {
        return database.isActive() && vaultConfig.enabled() && vaultConfig.encryptionPassphrase().isPresent()
            && !vaultConfig.encryptionPassphrase().get().isBlank();
    }

    public void onStartup(@Observes StartupEvent event) {
        boolean hasExistingCredential;
        if (useVault()) {
            hasExistingCredential = GoogleCredential.findByProvider("google") != null;
        } else {
            hasExistingCredential = memoryStore != null && memoryStore.refreshToken() != null;
        }

        if (hasExistingCredential) {
            Log.infof("CredentialVaultService: existing credential found on startup, scheduling renewal (mode: %s)",
                useVault() ? "vault" : "memory");
            scheduleRenewal();
            if (useVault()) {
                renewVaultAccessTokenIfNeeded();
            }
        } else {
            Log.info("CredentialVaultService: no existing credential, renewal will be scheduled on first authorization");
        }
    }

    void onRefreshTokenCaptured(@ObservesAsync RefreshTokenCapturedEvent event) {
        if (useVault()) {
            persistRefreshToken(event.refreshToken(), event.grantedScopes());
        } else {
            memoryStore = new MemoryCredential(event.refreshToken(), null, null, event.grantedScopes());
            Log.warn("Refresh token captured in MEMORY ONLY (vault disabled or no encryption-passphrase). "
                + "Token will be LOST on container restart. To persist, set qlawkus.google.vault.enabled=true "
                + "and qlawkus.google.vault.encryption-passphrase.");
        }
        scheduleRenewal();
    }

    @Transactional
    public void persistRefreshToken(String refreshToken, String grantedScopes) {
        AesEncryptor enc = getEncryptor();
        String encrypted = enc.encrypt(refreshToken);

        GoogleCredential credential = GoogleCredential.findByProvider("google");
        if (credential == null) {
            credential = new GoogleCredential();
            credential.provider = "google";
        }
        credential.encryptedRefreshToken = encrypted;
        credential.encryptedAccessToken = null;
        credential.expiresAt = null;
        credential.grantedScopes = grantedScopes;
        credential.persist();

        Log.info("Google refresh token persisted (encrypted)");
    }

    public void renewAccessToken() {
        if (useVault()) {
            renewVaultAccessToken();
        } else {
            renewMemoryAccessToken();
        }
    }

    @Transactional
    public void forceRenewAccessToken() {
        Log.info("Forcing Google access token renewal");
        renewAccessToken();
    }

    @Transactional
    void renewVaultAccessToken() {
        GoogleCredential credential = GoogleCredential.findByProvider("google");
        if (credential == null) {
            Log.debug("No Google credential stored, skipping renewal");
            return;
        }

        AesEncryptor enc = getEncryptor();
        String refreshToken = decryptStored(credential.encryptedRefreshToken);
        if (refreshToken == null) return;

        try {
            TokenResponse response = deviceFlowClient.refreshAccessToken(
                authConfig.requireClientId(),
                authConfig.requireClientSecret(),
                refreshToken,
                "refresh_token");

            if (response.error() != null) {
                vaultRenewalFailing = true;
                Log.errorf("Failed to renew Google access token: OAuth error %s. %s",
                    Problems.safeCode(response.error()), Problems.action(Problems.safeCode(response.error())));
                return;
            }

            credential.encryptedAccessToken = enc.encrypt(response.accessToken());
            credential.tokenType = response.tokenType();
            credential.expiresAt = Instant.now().plusSeconds(response.expiresIn());
            vaultRenewalFailing = false;

            if (response.refreshToken() != null && !response.refreshToken().equals(refreshToken)) {
                credential.encryptedRefreshToken = enc.encrypt(response.refreshToken());
                Log.info("Google refresh token rotated");
            }

            Log.infof("Google access token renewed (encrypted), expires in %ds", response.expiresIn());
        } catch (Exception e) {
            vaultRenewalFailing = true;
            Log.errorf(e, "Failed to renew Google access token: %s", Problems.explain(e));
        }
    }

    public boolean renewalFailing() {
        return vaultRenewalFailing;
    }

    @Transactional
    void renewVaultAccessTokenIfNeeded() {
        GoogleCredential credential = GoogleCredential.findByProvider("google");
        if (credential == null) return;

        if (credential.expiresAt != null && credential.expiresAt.isAfter(Instant.now().plusSeconds(60))) {
            Log.debug("Google access token still valid, skipping startup renewal");
            return;
        }

        Log.info("Google access token expired at startup, renewing now");
        renewVaultAccessToken();
    }

    void renewMemoryAccessToken() {
        MemoryCredential current = memoryStore;
        if (current == null || current.refreshToken() == null) {
            Log.debug("No in-memory Google credential, skipping renewal");
            return;
        }

        try {
            TokenResponse response = deviceFlowClient.refreshAccessToken(
                authConfig.requireClientId(),
                authConfig.requireClientSecret(),
                current.refreshToken(),
                "refresh_token");

            if (response.error() != null) {
                Log.errorf("Failed to renew in-memory Google access token: OAuth error %s. %s",
                    Problems.safeCode(response.error()), Problems.action(Problems.safeCode(response.error())));
                return;
            }

            String newRefresh = response.refreshToken() != null ? response.refreshToken() : current.refreshToken();
            memoryStore = new MemoryCredential(
                newRefresh,
                response.accessToken(),
                Instant.now().plusSeconds(response.expiresIn()),
                current.grantedScopes());

            Log.infof("In-memory Google access token renewed, expires in %ds", response.expiresIn());
        } catch (Exception e) {
            Log.errorf(e, "Failed to renew in-memory Google access token: %s", Problems.explain(e));
        }
    }

    @Transactional
    public String getAccessToken() {
        if (useVault()) {
            return getVaultAccessToken();
        }
        return getMemoryAccessToken();
    }

    private String getVaultAccessToken() {
        GoogleCredential credential = GoogleCredential.findByProvider("google");
        if (credential == null) return null;

        if (credential.expiresAt != null && credential.expiresAt.isAfter(Instant.now().plusSeconds(60))
            && credential.encryptedAccessToken != null) {
            return decryptStored(credential.encryptedAccessToken);
        }

        renewVaultAccessToken();

        credential = GoogleCredential.findByProvider("google");
        return credential != null && credential.encryptedAccessToken != null
            ? decryptStored(credential.encryptedAccessToken) : null;
    }

    private String getMemoryAccessToken() {
        MemoryCredential current = memoryStore;
        if (current == null) return null;

        if (current.expiresAt() != null && current.expiresAt().isAfter(Instant.now().plusSeconds(60))) {
            return current.accessToken();
        }

        renewMemoryAccessToken();
        MemoryCredential refreshed = memoryStore;
        return refreshed != null ? refreshed.accessToken() : null;
    }

    public boolean hasCredential() {
        if (useVault()) {
            return database.inTransaction(() -> GoogleCredential.findByProvider("google") != null);
        }
        MemoryCredential current = memoryStore;
        return current != null && current.refreshToken() != null;
    }

    /**
     * Whether a stored refresh token can be read back. False when nothing is stored and when the stored
     * credential cannot be decrypted, so a caller asking "is Google authorized" is not fooled by a
     * credential that no longer works.
     */
    public boolean hasUsableRefreshToken() {
        if (useVault()) {
            return database.inTransaction(() -> {
                GoogleCredential credential = GoogleCredential.findByProvider("google");
                return credential != null && decryptStored(credential.encryptedRefreshToken) != null;
            });
        }
        MemoryCredential current = memoryStore;
        return current != null && current.refreshToken() != null;
    }

    /**
     * The scopes the stored grant was authorized for, or empty when nothing is stored or the credential
     * predates the record of them.
     */
    public Optional<String> grantedScopes() {
        if (useVault()) {
            return database.inTransaction(() -> {
                GoogleCredential credential = GoogleCredential.findByProvider("google");
                return credential == null ? Optional.<String>empty() : Optional.ofNullable(credential.grantedScopes);
            });
        }
        MemoryCredential current = memoryStore;
        return current == null ? Optional.empty() : Optional.ofNullable(current.grantedScopes());
    }

    public String getDecryptedRefreshToken() {
        if (useVault()) {
            GoogleCredential credential = GoogleCredential.findByProvider("google");
            return credential != null ? decryptStored(credential.encryptedRefreshToken) : null;
        }
        MemoryCredential current = memoryStore;
        return current != null ? current.refreshToken() : null;
    }

    private String decryptStored(String ciphertext) {
        try {
            return getEncryptor().decrypt(ciphertext);
        } catch (CredentialDecryptionException e) {
            reportUndecryptableCredential();
            return null;
        }
    }

    private void reportUndecryptableCredential() {
        if (undecryptableReported.compareAndSet(false, true)) {
            Log.error("Stored Google credential (provider=google) cannot be decrypted: the vault passphrase "
                + "does not match the one it was encrypted with. Google is treated as not authorized; "
                + "re-authorize Google to replace the stored credential.");
        } else {
            Log.debug("Stored Google credential still cannot be decrypted; Google is treated as not authorized");
        }
    }

    private AesEncryptor getEncryptor() {
        if (encryptor == null) {
            String passphrase = vaultConfig.encryptionPassphrase()
                .orElseThrow(() -> new IllegalStateException(
                    "qlawkus.google.vault.encryption-passphrase is required when vault is enabled"));
            encryptor = new AesEncryptor(passphrase);
        }
        return encryptor;
    }

    private synchronized void scheduleRenewal() {
        if (renewalScheduled) return;
        String interval = vaultConfig.renewalIntervalSeconds() + "s";
        scheduler.newJob("google-token-renewal")
            .setInterval(interval)
            .setTask(ctx -> renewAccessToken())
            .schedule();
        renewalScheduled = true;
        Log.infof("Scheduled Google token renewal every %s (mode: %s)",
            interval, useVault() ? "vault" : "memory");
    }

    private record MemoryCredential(String refreshToken, String accessToken, Instant expiresAt,
                                    String grantedScopes) {}
}
