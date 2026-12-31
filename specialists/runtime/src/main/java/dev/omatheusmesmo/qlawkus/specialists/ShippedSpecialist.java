package dev.omatheusmesmo.qlawkus.specialists;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * A role an extension ships in {@code META-INF/qlawkus/specialists/<id>.md}.
 *
 * @param area the kind of work it belongs to, or null
 * @param score how it did when it was measured, or null
 */
public record ShippedSpecialist(String id, String description, String instructions, String area, ShippedScore score) {

    SpecialistDefinition definition() {
        return new SpecialistDefinition(id, instructions, SpecialistsConfig.Tier.DEFAULT, true, description, null);
    }

    String hash() {
        return hash(instructions);
    }

    static String hash(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
