package dev.omatheusmesmo.qlawkus.specialists;

import java.util.regex.Pattern;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One entry of the owner's catalog, as {@code specialists.json} stores it.
 *
 * @param description one line that says when to choose it, or {@code null}
 * @param shippedHash for an entry over a shipped role, the hash of the shipped instructions it was saved
 *        against, set by the catalog; {@code null} for the owner's own specialists
 */
@RegisterForReflection
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SpecialistDefinition(
        @NotBlank @jakarta.validation.constraints.Pattern(regexp = ID_FORMAT) String id,
        @NotBlank @Size(max = MAX_INSTRUCTIONS) String instructions,
        @NotNull SpecialistsConfig.Tier model, boolean enabled,
        @Size(max = MAX_DESCRIPTION) String description,
        @Size(max = 64) String shippedHash) {

    public static final int MAX_INSTRUCTIONS = 6_000;
    public static final int MAX_DESCRIPTION = 200;

    private static final String ID_FORMAT = "[a-z][a-z0-9-]{0,31}";
    private static final Pattern VALID_ID = Pattern.compile(ID_FORMAT);

    public SpecialistDefinition {
        if (instructions != null) {
            instructions = instructions.strip();
        }
        if (description != null) {
            description = description.isBlank() ? null : description.strip();
        }
    }

    public SpecialistDefinition(String id, String instructions, SpecialistsConfig.Tier model, boolean enabled) {
        this(id, instructions, model, enabled, null, null);
    }

    SpecialistDefinition described(String newDescription, String newShippedHash) {
        return new SpecialistDefinition(id, instructions, model, enabled, newDescription, newShippedHash);
    }

    public static boolean validId(String value) {
        return value != null && VALID_ID.matcher(value).matches();
    }
}
