package dev.omatheusmesmo.qlawkus.dto;

/**
 * The GitHub connection in use, without its token.
 *
 * @param login the account, or null when the token came from the configuration, which does not name it
 * @param source {@code owner} or {@code configuration}, or null when GitHub is not connected
 */
public record GitHubConnectionView(boolean connected, String login, String gitName, String gitEmail, String source) {
}
