package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * The database vault's readiness and the pieces of it that are absent, each named by its secrets keystore
 * alias. Every message about a token that would be lost at restart is built from here, so they cannot
 * disagree about what is missing. The sentence never carries a value or an environment variable.
 */
@ApplicationScoped
public class GoogleTokenStorage {

    static final String DATASOURCE_URL = "quarkus.datasource.\"google-auth\".jdbc.url";
    static final String DATASOURCE_USERNAME = "quarkus.datasource.\"google-auth\".username";
    static final String DATASOURCE_PASSWORD = "quarkus.datasource.\"google-auth\".password";
    static final String VAULT_ENABLED = "qlawkus.google.vault.enabled";
    static final String PASSPHRASE = "qlawkus.google.vault.encryption-passphrase";

    private final GoogleAuthDatabase database;
    private final GoogleVaultConfig vaultConfig;

    @Inject
    GoogleTokenStorage(GoogleAuthDatabase database, GoogleVaultConfig vaultConfig) {
        this.database = database;
        this.vaultConfig = vaultConfig;
    }

    /** Whether the credential goes to the database vault: the database is on, the vault is on, a passphrase is set. */
    boolean databaseVaultReady() {
        return database.isActive() && vaultConfig.enabled() && passphraseSet();
    }

    /** The aliases of the absent pieces of the database vault, in the order they are needed. */
    List<String> missing() {
        List<String> missing = new ArrayList<>();
        if (!database.isActive()) {
            missing.add(DATASOURCE_URL);
            missing.add(DATASOURCE_USERNAME);
            missing.add(DATASOURCE_PASSWORD);
        }
        if (!vaultConfig.enabled()) {
            missing.add(VAULT_ENABLED);
        }
        if (!passphraseSet()) {
            missing.add(PASSPHRASE);
        }
        return List.copyOf(missing);
    }

    /** One sentence that tells the owner which keystore aliases to store to keep the authorization. */
    String howToPersist() {
        return "store " + join(missing()) + " in the secrets keystore, restart, then authorize Google once more.";
    }

    private boolean passphraseSet() {
        Optional<String> passphrase = vaultConfig.encryptionPassphrase();
        return passphrase.isPresent() && !passphrase.get().isBlank();
    }

    private static String join(List<String> items) {
        int last = items.size() - 1;
        if (last < 1) {
            return String.join("", items);
        }
        return String.join(", ", items.subList(0, last)) + " and " + items.get(last);
    }
}
