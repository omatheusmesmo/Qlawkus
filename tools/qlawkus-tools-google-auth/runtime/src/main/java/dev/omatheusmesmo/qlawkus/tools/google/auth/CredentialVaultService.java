package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.eclipse.microprofile.rest.client.inject.RestClient;

import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.ops.StartupWork;
import io.quarkus.logging.Log;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduler;

@ApplicationScoped
public class CredentialVaultService {

    private static final String INVALID_GRANT = "invalid_grant";
    private static final Duration NOTICE_COOLDOWN = Duration.ofHours(24);

    private final GoogleVaultConfig vaultConfig;
    private final GoogleAuthConfig authConfig;
    private final GoogleDeviceFlowClient deviceFlowClient;
    private final Scheduler scheduler;
    private final GoogleAuthDatabase database;
    private final Instance<GoogleInvalidGrantNotifier> invalidGrantNotifier;
    private final GoogleKeystoreCredential keystoreCredential;
    private final GoogleTokenStorage storage;
    private final StartupWork startupWork;

    private volatile Clock clock = Clock.systemUTC();

    @Inject
    public CredentialVaultService(GoogleVaultConfig vaultConfig, GoogleAuthConfig authConfig,
            @RestClient GoogleDeviceFlowClient deviceFlowClient, Scheduler scheduler, GoogleAuthDatabase database,
            Instance<GoogleInvalidGrantNotifier> invalidGrantNotifier, GoogleKeystoreCredential keystoreCredential,
            GoogleTokenStorage storage, StartupWork startupWork) {
        this.vaultConfig = vaultConfig;
        this.authConfig = authConfig;
        this.deviceFlowClient = deviceFlowClient;
        this.scheduler = scheduler;
        this.database = database;
        this.invalidGrantNotifier = invalidGrantNotifier;
        this.keystoreCredential = keystoreCredential;
        this.storage = storage;
        this.startupWork = startupWork;
    }

    public void useClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    private volatile AesEncryptor encryptor;
    private volatile MemoryCredential memoryStore;
    private volatile boolean renewalScheduled;
    private volatile boolean vaultRenewalFailing;
    private volatile boolean memoryRenewalFailing;
    private volatile boolean memoryReauthorizationRequired;
    private volatile Instant memoryInvalidGrantNotifiedAt;
    private volatile boolean restored;
    private volatile boolean databaseHasCredential;
    private volatile boolean keystoreFailed;
    private final AtomicBoolean undecryptableReported = new AtomicBoolean();

    boolean useVault() {
        return storage.databaseVaultReady();
    }

    public void onStartup(@Observes StartupEvent event) {
        startupWork.start("google-credential", this::resumeStoredCredential);
    }

    /**
     * Schedules the renewal of a credential kept from an earlier run and, in the database vault, renews an expired
     * access token. It reads the store and calls Google, so the start does not wait for it.
     */
    public void resumeStoredCredential() {
        boolean hasExistingCredential;
        if (useVault()) {
            hasExistingCredential = database.inTransaction(() -> GoogleCredential.findByProvider("google") != null);
            databaseHasCredential = hasExistingCredential;
        } else {
            MemoryCredential current = local();
            hasExistingCredential = current != null && current.refreshToken() != null;
        }

        if (hasExistingCredential) {
            Log.infof("CredentialVaultService: existing credential found on startup, scheduling renewal (mode: %s)",
                    mode());
            scheduleRenewal();
            if (useVault()) {
                database.inTransaction(() -> {
                    renewVaultAccessTokenIfNeeded();
                    return null;
                });
            }
        } else {
            Log.info("CredentialVaultService: no existing credential, renewal will be scheduled on first authorization");
        }
    }

    void onRefreshTokenCaptured(@ObservesAsync RefreshTokenCapturedEvent event) {
        if (useVault()) {
            persistRefreshToken(event.refreshToken(), event.grantedScopes());
        } else {
            synchronized (this) {
                memoryStore = new MemoryCredential(event.refreshToken(), null, null, event.grantedScopes());
                restored = true;
            }
            memoryRenewalFailing = false;
            memoryReauthorizationRequired = false;
            memoryInvalidGrantNotifiedAt = null;
            storeInKeystore();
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
        credential.reauthorizationRequired = false;
        credential.invalidGrantNotifiedAt = null;
        credential.persist();
        databaseHasCredential = true;
        vaultRenewalFailing = false;

        Log.info("Google refresh token persisted (encrypted)");
    }

    public void renewAccessToken() {
        if (reauthorizationRequired()) {
            Log.debug("Google credential requires re-authorization, skipping renewal");
            return;
        }
        performAccessTokenRenewal();
    }

    @Transactional
    public void forceRenewAccessToken() {
        Log.info("Forcing Google access token renewal");
        performAccessTokenRenewal();
    }

    private void performAccessTokenRenewal() {
        if (useVault()) {
            database.inTransaction(() -> {
                renewVaultAccessToken();
                return null;
            });
        } else {
            renewMemoryAccessToken();
        }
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
        if (refreshToken == null) {
            return;
        }

        try {
            TokenResponse response = deviceFlowClient.refreshAccessToken(
                    authConfig.requireClientId(),
                    authConfig.requireClientSecret(),
                    refreshToken,
                    "refresh_token");

            if (response.error() != null) {
                String code = Problems.safeCode(response.error());
                vaultRenewalFailing = true;
                Log.errorf("Failed to renew Google access token: OAuth error %s. %s",
                        code, Problems.action(code));
                handleVaultRenewalError(credential, code);
                return;
            }

            credential.encryptedAccessToken = enc.encrypt(response.accessToken());
            credential.tokenType = response.tokenType();
            credential.expiresAt = clock.instant().plusSeconds(response.expiresIn());
            credential.reauthorizationRequired = false;
            credential.invalidGrantNotifiedAt = null;
            vaultRenewalFailing = false;

            if (response.refreshToken() != null && !response.refreshToken().equals(refreshToken)) {
                credential.encryptedRefreshToken = enc.encrypt(response.refreshToken());
                Log.info("Google refresh token rotated");
            }

            Log.infof("Google access token renewed (encrypted), expires in %ds", response.expiresIn());
        } catch (Exception e) {
            if (startupWork.stopping()) {
                Log.debug("Google access token renewal interrupted by the shutdown");
                return;
            }
            String code = Problems.code(e);
            vaultRenewalFailing = true;
            Log.errorf(e, "Failed to renew Google access token: %s", Problems.explain(e));
            handleVaultRenewalError(credential, code);
        }
    }

    private void handleVaultRenewalError(GoogleCredential credential, String errorCode) {
        if (!INVALID_GRANT.equals(errorCode)) {
            return;
        }
        credential.reauthorizationRequired = true;
        credential.encryptedAccessToken = null;
        credential.expiresAt = null;
        Instant now = clock.instant();
        if (isNoticeDue(credential.invalidGrantNotifiedAt, now) && sendInvalidGrantNotice()) {
            credential.invalidGrantNotifiedAt = now;
        }
    }

    public boolean renewalFailing() {
        return useVault() ? vaultRenewalFailing : memoryRenewalFailing;
    }

    public boolean reauthorizationRequired() {
        if (useVault()) {
            return database.inTransaction(() -> {
                GoogleCredential credential = GoogleCredential.findByProvider("google");
                return credential != null && credential.reauthorizationRequired;
            });
        }
        local();
        return memoryReauthorizationRequired;
    }

    @Transactional
    void renewVaultAccessTokenIfNeeded() {
        GoogleCredential credential = GoogleCredential.findByProvider("google");
        if (credential == null) {
            return;
        }

        if (credential.reauthorizationRequired) {
            Log.debug("Google credential requires re-authorization, skipping startup renewal");
            return;
        }

        if (credential.expiresAt != null
                && credential.expiresAt.isAfter(clock.instant().plusSeconds(60))) {
            Log.debug("Google access token still valid, skipping startup renewal");
            return;
        }

        Log.info("Google access token expired or missing at startup, renewing now");
        renewVaultAccessToken();
    }

    /** Whether a credential held outside the database vault survives a restart. */
    boolean keptInKeystore() {
        local();
        return !keystoreFailed;
    }

    /** Whether a credential survives a restart: in the database vault, or in the keystore while it works. */
    public boolean persistent() {
        return useVault() || keptInKeystore();
    }

    /** The sentence that names the keystore aliases to store to keep the credential, see {@link GoogleTokenStorage}. */
    public String howToPersist() {
        return storage.howToPersist();
    }

    private String mode() {
        if (useVault()) {
            return "vault";
        }
        return keptInKeystore() ? "keystore" : "memory";
    }

    private MemoryCredential local() {
        if (!restored) {
            restore();
        }
        return memoryStore;
    }

    private synchronized void restore() {
        if (restored) {
            return;
        }
        try {
            keystoreCredential.load().ifPresent(stored -> {
                memoryStore = new MemoryCredential(stored.refreshToken(), null, null, stored.grantedScopes());
                memoryReauthorizationRequired = stored.reauthorizationRequired();
            });
        } catch (RuntimeException e) {
            keystoreFailed = true;
            Log.warnf(e, "The Google credential could not be read from the secrets keystore: %s", Problems.explain(e));
        }
        restored = true;
    }

    private void storeInKeystore() {
        MemoryCredential current = memoryStore;
        try {
            keystoreCredential.save(new GoogleKeystoreCredential.Stored(
                    current.refreshToken(), current.grantedScopes(), memoryReauthorizationRequired));
            keystoreFailed = false;
            Log.info("Google refresh token stored in the secrets keystore");
        } catch (RuntimeException e) {
            keystoreFailed = true;
            Log.warnf("The Google credential could not be stored in the secrets keystore, so it is lost on "
                    + "restart: %s To keep it: %s", Problems.explain(e), storage.howToPersist());
        }
    }

    void renewMemoryAccessToken() {
        MemoryCredential current = local();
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
                String code = Problems.safeCode(response.error());
                memoryRenewalFailing = true;
                Log.errorf("Failed to renew in-memory Google access token: OAuth error %s. %s",
                        code, Problems.action(code));
                handleMemoryRenewalError(current, code);
                return;
            }

            String newRefresh = response.refreshToken() != null ? response.refreshToken() : current.refreshToken();
            memoryStore = new MemoryCredential(
                    newRefresh,
                    response.accessToken(),
                    clock.instant().plusSeconds(response.expiresIn()),
                    current.grantedScopes());
            boolean storedStateChanged = memoryReauthorizationRequired || !newRefresh.equals(current.refreshToken());
            memoryRenewalFailing = false;
            memoryReauthorizationRequired = false;
            memoryInvalidGrantNotifiedAt = null;
            if (storedStateChanged) {
                storeInKeystore();
            }

            Log.infof("In-memory Google access token renewed, expires in %ds", response.expiresIn());
        } catch (Exception e) {
            String code = Problems.code(e);
            memoryRenewalFailing = true;
            Log.errorf(e, "Failed to renew in-memory Google access token: %s", Problems.explain(e));
            handleMemoryRenewalError(current, code);
        }
    }

    private void handleMemoryRenewalError(MemoryCredential current, String errorCode) {
        if (!INVALID_GRANT.equals(errorCode)) {
            return;
        }
        boolean alreadyRefused = memoryReauthorizationRequired;
        memoryReauthorizationRequired = true;
        memoryStore = new MemoryCredential(current.refreshToken(), null, null, current.grantedScopes());
        if (!alreadyRefused) {
            storeInKeystore();
        }
        Instant now = clock.instant();
        if (isNoticeDue(memoryInvalidGrantNotifiedAt, now) && sendInvalidGrantNotice()) {
            memoryInvalidGrantNotifiedAt = now;
        }
    }

    private boolean isNoticeDue(Instant lastNotifiedAt, Instant now) {
        return lastNotifiedAt == null || !now.isBefore(lastNotifiedAt.plus(NOTICE_COOLDOWN));
    }

    /**
     * Sends the notice outside the credential transaction: it reads the owner's chat from another
     * datasource, which cannot join this one, and a failed notice must not undo the recorded refusal.
     */
    private boolean sendInvalidGrantNotice() {
        if (invalidGrantNotifier == null || invalidGrantNotifier.isUnsatisfied()) {
            return false;
        }
        try {
            return QuarkusTransaction.suspendingExisting().call(() -> invalidGrantNotifier.get().notifyOwner());
        } catch (RuntimeException failure) {
            Log.warnf("The Google re-authorization notice could not be sent: error=%s",
                    failure.getClass().getSimpleName());
            return false;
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
        if (credential == null || credential.reauthorizationRequired) {
            return null;
        }

        if (credential.expiresAt != null
                && credential.expiresAt.isAfter(clock.instant().plusSeconds(60))
                && credential.encryptedAccessToken != null) {
            return decryptStored(credential.encryptedAccessToken);
        }

        renewVaultAccessToken();

        credential = GoogleCredential.findByProvider("google");
        return credential != null && !credential.reauthorizationRequired && credential.encryptedAccessToken != null
                ? decryptStored(credential.encryptedAccessToken)
                : null;
    }

    private String getMemoryAccessToken() {
        MemoryCredential current = local();
        if (current == null || memoryReauthorizationRequired) {
            return null;
        }

        if (current.expiresAt() != null
                && current.expiresAt().isAfter(clock.instant().plusSeconds(60))
                && current.accessToken() != null) {
            return current.accessToken();
        }

        renewMemoryAccessToken();
        MemoryCredential refreshed = memoryStore;
        return !memoryReauthorizationRequired && refreshed != null ? refreshed.accessToken() : null;
    }

    /**
     * Whether an account was connected, without a query: the tool catalog asks on every turn. A credential Google
     * refuses still counts, so the owner hears from the tool that it has to be authorized again.
     */
    public boolean connected() {
        return useVault() ? databaseHasCredential : hasCredential();
    }

    public boolean hasCredential() {
        if (useVault()) {
            return database.inTransaction(() -> GoogleCredential.findByProvider("google") != null);
        }
        MemoryCredential current = local();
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
        MemoryCredential current = local();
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
                return credential == null ? Optional.<String> empty() : Optional.ofNullable(credential.grantedScopes);
            });
        }
        MemoryCredential current = local();
        return current == null ? Optional.empty() : Optional.ofNullable(current.grantedScopes());
    }

    public String getDecryptedRefreshToken() {
        if (useVault()) {
            GoogleCredential credential = GoogleCredential.findByProvider("google");
            return credential != null ? decryptStored(credential.encryptedRefreshToken) : null;
        }
        MemoryCredential current = local();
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
        if (renewalScheduled) {
            return;
        }
        String interval = vaultConfig.renewalIntervalSeconds() + "s";
        scheduler.newJob("google-token-renewal")
                .setInterval(interval)
                .setDelayed(interval)
                .setTask(ctx -> renewAccessToken())
                .schedule();
        renewalScheduled = true;
        Log.infof("Scheduled Google token renewal every %s (mode: %s)",
                interval, mode());
    }

    private record MemoryCredential(String refreshToken, String accessToken, Instant expiresAt,
            String grantedScopes) {
    }
}
