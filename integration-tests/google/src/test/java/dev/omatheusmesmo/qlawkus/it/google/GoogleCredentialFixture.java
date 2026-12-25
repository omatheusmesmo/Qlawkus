package dev.omatheusmesmo.qlawkus.it.google;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.tools.google.auth.AesEncryptor;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleCredential;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleVaultConfig;

@ApplicationScoped
public class GoogleCredentialFixture {

    public static final String ACCESS_TOKEN = "test-access-token";

    @Inject
    GoogleVaultConfig vaultConfig;

    @Transactional
    public void authorized() {
        GoogleCredential.deleteAll();
        AesEncryptor encryptor = encryptor();
        GoogleCredential credential = credential(encryptor.encrypt("test-refresh-token"));
        credential.encryptedAccessToken = encryptor.encrypt(ACCESS_TOKEN);
        credential.expiresAt = Instant.now().plus(1, ChronoUnit.HOURS);
        credential.persist();
    }

    @Transactional
    public void refreshTokenOnly() {
        GoogleCredential.deleteAll();
        credential(encryptor().encrypt("test-refresh-token")).persist();
    }

    @Transactional
    public void notAuthorized() {
        GoogleCredential.deleteAll();
    }

    private AesEncryptor encryptor() {
        return new AesEncryptor(vaultConfig.encryptionPassphrase().orElseThrow());
    }

    private static GoogleCredential credential(String encryptedRefreshToken) {
        GoogleCredential credential = new GoogleCredential();
        credential.provider = "google";
        credential.encryptedRefreshToken = encryptedRefreshToken;
        credential.tokenType = "Bearer";
        return credential;
    }
}
