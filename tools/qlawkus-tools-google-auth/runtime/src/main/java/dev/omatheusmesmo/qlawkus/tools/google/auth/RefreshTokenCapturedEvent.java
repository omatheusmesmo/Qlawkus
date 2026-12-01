package dev.omatheusmesmo.qlawkus.tools.google.auth;

/**
 * A refresh token was obtained. {@code grantedScopes} is the space-separated scope list the authorization
 * asked for, kept with the credential so a later change of scopes can ask for consent again.
 */
public record RefreshTokenCapturedEvent(String refreshToken, String grantedScopes) {
}
