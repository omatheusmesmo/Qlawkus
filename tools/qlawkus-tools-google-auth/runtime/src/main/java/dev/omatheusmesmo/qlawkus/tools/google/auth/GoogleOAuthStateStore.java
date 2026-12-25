package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;

/**
 * Holds the one-time state tokens of a Google sign-in, each with the PKCE code verifier issued next to it.
 * They live in the Google database when it is configured, and in memory when it is not: a token lasts ten
 * minutes and is read back by the same instance that issued it, so losing them on a restart only asks the
 * owner to start the sign-in again. Consuming a token returns its verifier and deletes both, so neither
 * can be replayed. A token stored before PKCE existed has no verifier and still completes without one.
 */
@ApplicationScoped
public class GoogleOAuthStateStore {

    private static final long EXPIRY_SECONDS = 600;
    private SecureRandom random;
    private final Map<String, GoogleOAuthState> inMemory = new ConcurrentHashMap<>();

    private final GoogleAuthDatabase database;

    @Inject
    public GoogleOAuthStateStore(GoogleAuthDatabase database) {
        this.database = database;
    }

    @PostConstruct
    void init() {
        this.random = new SecureRandom();
    }

    /**
     * A freshly issued state: the token that travels in the consent URL and the S256 challenge derived
     * from the verifier kept here. The verifier itself never leaves the store except through
     * {@link #consume}.
     */
    public record IssuedState(String token, String codeChallenge) {
    }

    public IssuedState issue() {
        return issue(null, null, null);
    }

    public IssuedState issue(String memoryId, String providerId, String chatId) {
        return issue(memoryId, providerId, chatId, null);
    }

    public IssuedState issue(String memoryId, String providerId, String chatId, String requestedScopes) {
        GoogleOAuthState entity = newState(memoryId, providerId, chatId, requestedScopes);
        if (database.isActive()) {
            database.inTransaction(() -> persist(entity));
        } else {
            inMemory.values().removeIf(state -> state.expiresAt.isBefore(Instant.now()));
            inMemory.put(entity.token, entity);
        }
        Log.debugf("GoogleOAuthStateStore: issued state token (memoryId=%s provider=%s chatId=%s)",
                memoryId, providerId, chatId);
        return new IssuedState(entity.token, challengeOf(entity.codeVerifier));
    }

    public GoogleOAuthState consume(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        GoogleOAuthState entity = database.isActive()
                ? database.inTransaction(() -> takeFromDatabase(token))
                : inMemory.remove(token);
        if (entity == null) {
            Log.warn("GoogleOAuthStateStore: unknown state token. Start the authorization again.");
            return null;
        }
        if (entity.expiresAt.isBefore(Instant.now())) {
            Log.warn("GoogleOAuthStateStore: expired state token. Start the authorization again.");
            return null;
        }
        return entity;
    }

    private GoogleOAuthState newState(String memoryId, String providerId, String chatId, String requestedScopes) {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        GoogleOAuthState entity = new GoogleOAuthState();
        entity.token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        entity.expiresAt = Instant.now().plusSeconds(EXPIRY_SECONDS);
        entity.memoryId = memoryId;
        entity.providerId = providerId;
        entity.chatId = chatId;
        entity.codeVerifier = newVerifier();
        entity.requestedScopes = requestedScopes;
        return entity;
    }

    private String newVerifier() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String challengeOf(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required for PKCE", unavailable);
        }
    }

    private Object persist(GoogleOAuthState entity) {
        GoogleOAuthState.deleteExpired();
        entity.persist();
        return entity;
    }

    private GoogleOAuthState takeFromDatabase(String token) {
        GoogleOAuthState entity = GoogleOAuthState.findByToken(token);
        if (entity != null) {
            entity.delete();
        }
        return entity;
    }
}
