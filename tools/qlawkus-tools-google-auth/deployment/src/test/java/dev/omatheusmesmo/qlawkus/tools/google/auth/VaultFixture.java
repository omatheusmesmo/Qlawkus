package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.Optional;

/**
 * A vault whose database, vault settings and keystore state are planted, with the token calls stubbed off.
 * {@code keptInKeystore} is the keystore state: false is the memory-only case the owner is warned about.
 */
final class VaultFixture {

    private VaultFixture() {
    }

    static CredentialVaultService vault(boolean datasource, boolean vaultEnabled, Optional<String> passphrase,
            boolean keptInKeystore) {
        GoogleAuthDatabase database = mock(GoogleAuthDatabase.class);
        when(database.isActive()).thenReturn(datasource);
        GoogleVaultConfig vaultConfig = mock(GoogleVaultConfig.class);
        when(vaultConfig.enabled()).thenReturn(vaultEnabled);
        when(vaultConfig.encryptionPassphrase()).thenReturn(passphrase);

        CredentialVaultService vault = new CredentialVaultService();
        vault.database = database;
        vault.vaultConfig = vaultConfig;
        vault.storage = new GoogleTokenStorage(database, vaultConfig);
        CredentialVaultService vaults = spy(vault);
        doReturn(keptInKeystore).when(vaults).keptInKeystore();
        doReturn(false).when(vaults).hasCredential();
        doReturn(false).when(vaults).reauthorizationRequired();
        doReturn(null).when(vaults).getAccessToken();
        doReturn(null).when(vaults).getDecryptedRefreshToken();
        return vaults;
    }
}
