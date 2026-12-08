package dev.omatheusmesmo.qlawkus.console.onboarding;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SetupStateGitHubTest {

    private static final String KEYSTORE_SPELLING = SetupState.GITHUB_TOKEN.toLowerCase(Locale.ROOT);

    @AfterEach
    void clear() {
        System.clearProperty(SetupState.GITHUB_TOKEN);
        System.clearProperty(KEYSTORE_SPELLING);
    }

    @Test
    void aTokenReadBackFromTheKeystoreCountsAsConfigured() {
        System.setProperty(KEYSTORE_SPELLING, "from-keystore");

        assertTrue(new SetupState(null).githubConfigured());
    }

    @Test
    void aTokenSuppliedAtDeployTimeCountsAsConfigured() {
        System.setProperty(SetupState.GITHUB_TOKEN, "from-deploy");

        assertTrue(new SetupState(null).githubConfigured());
    }

    @Test
    void noTokenIsNotConfigured() {
        assertFalse(new SetupState(null).githubConfigured());
    }
}
