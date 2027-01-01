package dev.omatheusmesmo.qlawkus.triggers;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks a trigger credential in constant time. A request is accepted only when the trigger has a secret and
 * the credential matches it: a name that is not configured, or one without a secret, is compared against a
 * fixed one instead. Both checks are always made and only the one of the trigger counts, so neither a name nor the
 * mode of a trigger shows in the time of a refusal. HMAC follows GitHub: {@code sha256=}
 * and the hex HMAC-SHA256 of the raw body.
 */
public final class TriggerAuth {

    private static final String DUMMY_SECRET = "dummy-trigger-secret-not-used";
    private static final String HMAC = "HmacSHA256";
    private static final String SIGNATURE_PREFIX = "sha256=";
    private static final int DIGEST_BYTES = 32;
    private static final String BEARER = "Bearer ";

    private TriggerAuth() {
    }

    /**
     * Whether the credential of a request is the one of the trigger.
     *
     * @param secret the secret of the trigger, or {@code null} when it has none or is not configured
     */
    public static TriggerDecision decide(TriggerAuthMode mode, String secret, String authorization, String signature,
            byte[] body) {
        boolean configured = secret != null && !secret.isBlank();
        String expected = configured ? secret : DUMMY_SECRET;
        byte[] payload = body == null ? new byte[0] : body;
        boolean token = bearer(expected, authorization);
        boolean signed = hmac(expected, signature, payload);
        boolean matched = switch (mode) {
            case BEARER -> token;
            case HMAC -> signed;
        };
        return configured && matched ? TriggerDecision.ACCEPTED : TriggerDecision.UNAUTHORIZED;
    }

    /** The {@code X-Hub-Signature-256} value of {@code body} under {@code secret}, as GitHub sends it. */
    public static String sign(String secret, byte[] body) {
        return SIGNATURE_PREFIX + HexFormat.of().formatHex(digest(secret, body));
    }

    private static boolean bearer(String secret, String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            MessageDigest.isEqual(sha256(secret), sha256(DUMMY_SECRET));
            return false;
        }
        String token = authorization.substring(BEARER.length()).strip();
        return MessageDigest.isEqual(sha256(secret), sha256(token));
    }

    private static boolean hmac(String secret, String signature, byte[] body) {
        byte[] expected = digest(secret, body);
        byte[] provided = decode(signature);
        if (provided == null) {
            MessageDigest.isEqual(expected, expected);
            return false;
        }
        return MessageDigest.isEqual(expected, provided);
    }

    private static byte[] decode(String signature) {
        if (signature == null || !signature.startsWith(SIGNATURE_PREFIX)
                || signature.length() != SIGNATURE_PREFIX.length() + DIGEST_BYTES * 2) {
            return null;
        }
        try {
            byte[] decoded = HexFormat.of().parseHex(signature, SIGNATURE_PREFIX.length(), signature.length());
            return decoded.length == DIGEST_BYTES ? decoded : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static byte[] digest(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC));
            return mac.doFinal(body);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", failure);
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }
}
