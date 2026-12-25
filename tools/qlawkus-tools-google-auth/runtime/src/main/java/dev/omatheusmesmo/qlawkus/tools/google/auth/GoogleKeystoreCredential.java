package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;

/**
 * The Google credential kept in the encrypted secrets keystore, for an installation without the database
 * vault. Only what is needed to ask Google for access again is kept: the access token stays in memory.
 */
@ApplicationScoped
public class GoogleKeystoreCredential {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ALIAS = "qlawkus.google-credential";
    private static final String REFRESH_TOKEN = "refreshToken";
    private static final String GRANTED_SCOPES = "grantedScopes";
    private static final String REAUTHORIZATION_REQUIRED = "reauthorizationRequired";

    private final KeystoreSecretWriter keystore;

    @Inject
    public GoogleKeystoreCredential(KeystoreSecretWriter keystore) {
        this.keystore = keystore;
    }

    Optional<Stored> load() {
        return keystore.readSecret(ALIAS).map(GoogleKeystoreCredential::parse);
    }

    void save(Stored credential) {
        keystore.setSecret(ALIAS, MAPPER.createObjectNode()
                .put(REFRESH_TOKEN, credential.refreshToken())
                .put(GRANTED_SCOPES, credential.grantedScopes())
                .put(REAUTHORIZATION_REQUIRED, credential.reauthorizationRequired())
                .toString());
    }

    private static Stored parse(String value) {
        try {
            JsonNode json = MAPPER.readTree(value);
            if (!json.hasNonNull(REFRESH_TOKEN)) {
                throw new IllegalStateException("The stored Google credential has no refresh token");
            }
            return new Stored(
                    json.get(REFRESH_TOKEN).asText(),
                    json.hasNonNull(GRANTED_SCOPES) ? json.get(GRANTED_SCOPES).asText() : null,
                    json.path(REAUTHORIZATION_REQUIRED).asBoolean());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The stored Google credential cannot be parsed");
        }
    }

    record Stored(String refreshToken, String grantedScopes, boolean reauthorizationRequired) {
    }
}
