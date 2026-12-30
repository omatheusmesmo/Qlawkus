package dev.omatheusmesmo.qlawkus.specialists;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** A role an extension ships in {@code META-INF/qlawkus/specialists/<id>.md}. */
public record ShippedSpecialist(String id, String description, String instructions) {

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
