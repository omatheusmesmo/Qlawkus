package dev.omatheusmesmo.qlawkus.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Body for creating a task session through the REST API. */
public record CreateSessionRequest(
        @Size(max = 200) String title,
        @Pattern(regexp = "persistent|ephemeral", flags = Pattern.Flag.CASE_INSENSITIVE,
                message = "lifetime must be persistent or ephemeral.")
        String lifetime) {
}
