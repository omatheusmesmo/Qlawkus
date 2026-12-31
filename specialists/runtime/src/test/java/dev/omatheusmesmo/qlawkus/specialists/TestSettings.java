package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Duration;
import java.util.List;

/** The specialists configuration of a test, with the defaults of the extension where the test does not care. */
record TestSettings(List<SpecialistsConfig.Tier> allowedModels, SpecialistsConfig.ShippedSettings shipped,
        int timeoutSeconds, int maxOutputTokens, int maxSnapshotBytes, int maxAnswerBytes, int maxReportedTokens,
        SpecialistsConfig.CrewSettings crew) implements SpecialistsConfig {

    static TestSettings of(SpecialistsConfig.Tier... tiers) {
        return new TestSettings(List.of(tiers), () -> true, 5, 5_120, 16_384, 6_144, 16_000,
                CrewFixtures.settings(true, 4, 2, Duration.ofMinutes(10), 4000, 20));
    }

    TestSettings withShipped(boolean enabled) {
        return new TestSettings(allowedModels, () -> enabled, timeoutSeconds, maxOutputTokens, maxSnapshotBytes,
                maxAnswerBytes, maxReportedTokens, crew);
    }

    TestSettings withTimeout(int seconds) {
        return new TestSettings(allowedModels, shipped, seconds, maxOutputTokens, maxSnapshotBytes, maxAnswerBytes,
                maxReportedTokens, crew);
    }

    TestSettings withLimits(int outputTokens, int snapshotBytes, int answerBytes, int reportedTokens) {
        return new TestSettings(allowedModels, shipped, timeoutSeconds, outputTokens, snapshotBytes, answerBytes,
                reportedTokens, crew);
    }

    TestSettings withCrew(SpecialistsConfig.CrewSettings settings) {
        return new TestSettings(allowedModels, shipped, timeoutSeconds, maxOutputTokens, maxSnapshotBytes,
                maxAnswerBytes, maxReportedTokens, settings);
    }
}
