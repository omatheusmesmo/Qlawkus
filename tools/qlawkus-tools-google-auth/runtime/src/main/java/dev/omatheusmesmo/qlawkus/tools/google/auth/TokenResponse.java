package dev.omatheusmesmo.qlawkus.tools.google.auth;

import com.fasterxml.jackson.annotation.JsonProperty;

public record TokenResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("token_type") String tokenType,
        @JsonProperty("expires_in") int expiresIn,
        @JsonProperty("error") String error,
        @JsonProperty("error_description") String errorDescription,
        @JsonProperty("scope") String scope) {

    public TokenResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            int expiresIn,
            String error,
            String errorDescription) {
        this(accessToken, refreshToken, tokenType, expiresIn, error, errorDescription, null);
    }
}
