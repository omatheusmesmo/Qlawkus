package dev.omatheusmesmo.qlawkus.tools.google.auth;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;

@ApplicationScoped
public class GoogleDiagnostics implements DiagnosticsContributor {

    private static final String ACTION = "Google tokens are lost on restart. Set QUARKUS_DATASOURCE_GOOGLE_AUTH_JDBC_URL "
            + "(with its username and password), QLAWKUS_VAULT_ENABLED=true and QLAWKUS_VAULT_PASSPHRASE, then re-authorize.";

    private static final String AUTHORIZE_ACTION =
            "Google is not authorized: authorize it from the console or with startGoogleAuthorization.";

    private final GoogleAuthDatabase database;
    private final GoogleVaultConfig vaultConfig;
    private final CredentialVaultService vault;

    @Inject
    GoogleDiagnostics(GoogleAuthDatabase database, GoogleVaultConfig vaultConfig, CredentialVaultService vault) {
        this.database = database;
        this.vaultConfig = vaultConfig;
        this.vault = vault;
    }

    @Override
    public List<DiagnosticLine> lines() {
        boolean authorized = vault.hasCredential();
        if (vault.useVault()) {
            return List.of(new DiagnosticLine("google",
                    "datasource=on vault=db authorized=%s".formatted(yesNo(authorized)),
                    authorized ? DiagnosticLine.Severity.OK : DiagnosticLine.Severity.DEGRADED,
                    authorized ? null : AUTHORIZE_ACTION));
        }
        return List.of(new DiagnosticLine("google",
                "datasource=%s vault=memory authorized=%s missing=%s".formatted(
                        onOff(database.isActive()), yesNo(authorized), missing()),
                DiagnosticLine.Severity.DEGRADED, ACTION));
    }

    private String missing() {
        List<String> missing = new ArrayList<>();
        if (!database.isActive()) {
            missing.add("datasource");
        }
        if (!vaultConfig.enabled()) {
            missing.add("vault");
        }
        if (vaultConfig.encryptionPassphrase().filter(passphrase -> !passphrase.isBlank()).isEmpty()) {
            missing.add("passphrase");
        }
        return String.join(",", missing);
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    private static String yesNo(boolean value) {
        return value ? "yes" : "no";
    }
}
