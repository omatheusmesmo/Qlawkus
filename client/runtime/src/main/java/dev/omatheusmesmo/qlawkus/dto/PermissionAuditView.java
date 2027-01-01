package dev.omatheusmesmo.qlawkus.dto;

import dev.omatheusmesmo.qlawkus.permission.PermissionAuditEntry;

/**
 * The API view of one recorded change of the permission policy, or of one call that ran under a temporary grant.
 */
public record PermissionAuditView(String at, String actor, String channel, String target, String before,
        String after, String approvedBy, String requestId, String kind) {

    /** An entry of the policy audit log, which also records the creation, the revocation and the expiry of a grant. */
    public static PermissionAuditView of(PermissionAuditEntry entry) {
        return of(entry, "policy");
    }

    /** An entry of the named log: {@code policy} or {@code grant-use}. */
    public static PermissionAuditView of(PermissionAuditEntry entry, String kind) {
        return new PermissionAuditView(entry.at().toString(), entry.actor(), entry.channel(), entry.target(),
                entry.before(), entry.after(), entry.approvedBy(), entry.requestId(), kind);
    }
}
