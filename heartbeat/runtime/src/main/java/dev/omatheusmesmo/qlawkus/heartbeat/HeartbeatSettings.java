package dev.omatheusmesmo.qlawkus.heartbeat;

import java.util.Locale;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
public record HeartbeatSettings(boolean enabled,
        @Min(1) @Max(HeartbeatSettings.MAX_INTERVAL_MINUTES) int intervalMinutes,
        @Size(max = HeartbeatSettings.MAX_PROMPT_LENGTH) String prompt,
        @Pattern(regexp = "[a-z][a-z0-9-]{0,31}") String provider) {

    static final int MAX_PROMPT_LENGTH = 1000;
    static final int MAX_INTERVAL_MINUTES = 1440;
    /** In place of a provider name: alerts are not sent anywhere. */
    static final String LOCAL = "local";

    public HeartbeatSettings {
        prompt = prompt == null ? "" : prompt.strip();
        provider = provider == null || provider.isBlank() ? null : provider.strip().toLowerCase(Locale.ROOT);
    }

    /** These settings with what is given changed: what is null or blank stays as it is. */
    HeartbeatSettings with(Boolean enabled, Integer intervalMinutes, String prompt, String provider) {
        String target = provider == null || provider.isBlank() ? this.provider : provider.strip();
        return new HeartbeatSettings(enabled == null ? this.enabled : enabled,
                intervalMinutes == null ? this.intervalMinutes : intervalMinutes,
                prompt == null || prompt.isBlank() ? this.prompt : prompt,
                LOCAL.equalsIgnoreCase(target) ? null : target);
    }
}
