package dev.omatheusmesmo.qlawkus.dto;

/**
 * A GitHub token the owner connects with, and the author of commits when it is not the account.
 */
public record GitHubConnectionRequest(String token, String gitName, String gitEmail) {

    /** Leaves the token out. */
    @Override
    public String toString() {
        return "GitHubConnectionRequest[gitName=" + gitName + "]";
    }
}
