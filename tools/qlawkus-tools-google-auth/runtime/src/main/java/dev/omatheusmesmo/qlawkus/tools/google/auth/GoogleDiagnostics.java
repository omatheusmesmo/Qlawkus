package dev.omatheusmesmo.qlawkus.tools.google.auth;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;

@ApplicationScoped
public class GoogleDiagnostics implements DiagnosticsContributor {

    private static final String LOST_ACTION = "Google tokens are lost on restart: the secrets keystore could not be "
            + "read or written (see the log).";

    private static final String AUTHORIZE_ACTION =
            "Google is not authorized: authorize it from the console or with startGoogleAuthorization.";

    private static final String RENEW_ACTION = "Google refused to renew the stored credential (the last renewal error "
            + "is in the log). Authorize Google again from the console or with startGoogleAuthorization.";

    private final GoogleAuthDatabase database;
    private final CredentialVaultService vault;

    @Inject
    GoogleDiagnostics(GoogleAuthDatabase database, CredentialVaultService vault) {
        this.database = database;
        this.vault = vault;
    }

    @Override
    public List<DiagnosticLine> lines() {
        boolean hasCredential = vault.hasCredential();
        boolean reauthRequired = vault.reauthorizationRequired();
        boolean renewalFailing = vault.renewalFailing();
        if (vault.useVault()) {
            return List.of(storedLine("datasource=on vault=db", hasCredential, reauthRequired, renewalFailing));
        }
        String datasource = "datasource=" + (database.isActive() ? "on" : "off");
        if (vault.keptInKeystore()) {
            return List.of(storedLine(datasource + " vault=keystore", hasCredential, reauthRequired, renewalFailing));
        }
        boolean authorized = hasCredential && !reauthRequired && !renewalFailing;
        return List.of(degraded(datasource + " vault=memory authorized=" + (authorized ? "yes" : "no"), LOST_ACTION));
    }

    private DiagnosticLine storedLine(String store, boolean hasCredential, boolean reauthRequired,
            boolean renewalFailing) {
        if (!hasCredential) {
            return degraded(store + " authorized=no", AUTHORIZE_ACTION);
        }
        if (reauthRequired) {
            return degraded(store + " authorized=no renew=invalid_grant", RENEW_ACTION);
        }
        if (renewalFailing) {
            return degraded(store + " authorized=no renew=failed", RENEW_ACTION);
        }
        return new DiagnosticLine("google", store + " authorized=yes", DiagnosticLine.Severity.OK, null);
    }

    private static DiagnosticLine degraded(String summary, String action) {
        return new DiagnosticLine("google", summary, DiagnosticLine.Severity.DEGRADED, action);
    }
}
