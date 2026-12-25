package dev.omatheusmesmo.qlawkus.tools.google.auth;

/**
 * Thrown before any Google call when no credential is stored or in memory, so the request is never sent
 * without an access token. The tools turn it into {@link #MESSAGE} through {@link GoogleApiDiagnostics}.
 */
public class GoogleNotConnectedException extends RuntimeException {

    public static final String MESSAGE = "Google is not connected. Ask the owner to authorize it with startGoogleAuthorization, then retry.";

    static final String VAULT_MISSING_MESSAGE = "Google tools are off in this build: it has no credential vault to keep a token. "
            + "Rebuild with qlawkus.google.vault.enabled=true (QLAWKUS_VAULT_ENABLED=true).";

    private final String ownerMessage;

    public GoogleNotConnectedException() {
        this("Google is not connected: no credential is stored or in memory", MESSAGE);
    }

    private GoogleNotConnectedException(String detail, String ownerMessage) {
        super(detail);
        this.ownerMessage = ownerMessage;
    }

    /** The refusal of a build without the credential vault, where an authorization could not be kept. */
    public static GoogleNotConnectedException vaultMissing() {
        return new GoogleNotConnectedException("Google is not connected: this build has no credential vault",
                VAULT_MISSING_MESSAGE);
    }

    /**
     * The refusal of a credential that would be lost at the next restart: the keystore cannot keep it and the
     * database vault is not set up. It names the keystore aliases that would keep it.
     */
    public static GoogleNotConnectedException notPersisted(String howToPersist) {
        return new GoogleNotConnectedException("Google is not connected: the credential is kept in memory only",
                "Google is not connected. This instance keeps the Google authorization in memory only, because the "
                        + "secrets keystore cannot be read or written (see the log), so it is lost at the next restart. "
                        + "To keep it: " + howToPersist + " Until then, authorizing again with startGoogleAuthorization "
                        + "works, but it does not survive the next restart.");
    }

    /** The text the tool returns to the model. */
    public String getOwnerMessage() {
        return ownerMessage;
    }
}
