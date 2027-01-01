package dev.omatheusmesmo.qlawkus.triggers;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.secrets.SecretPropertyCatalog;

class TriggerSecretTest {

    @Test
    void theSecretOfATriggerIsAKeystoreProperty() {
        assertTrue(SecretPropertyCatalog.isSecret("qlawkus.triggers.\"github-deploy\".secret"));
        assertTrue(SecretPropertyCatalog.isSecret("qlawkus.triggers.github-deploy.secret"));
        assertFalse(SecretPropertyCatalog.isSecret("qlawkus.triggers.\"github-deploy\".prompt"));
    }
}
