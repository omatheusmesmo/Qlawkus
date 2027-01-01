package dev.omatheusmesmo.qlawkus.dto;

import dev.omatheusmesmo.qlawkus.permission.TemporaryGrants;

/**
 * The API view of one temporary grant in force.
 */
public record TemporaryGrantView(String id, String tool, String conversation, String expiresAt, String grantedBy,
        String channel, String requestId) {

    public static TemporaryGrantView of(TemporaryGrants.Grant grant) {
        return new TemporaryGrantView(grant.id(), grant.tool(), grant.conversation(), grant.expiresAt().toString(),
                grant.grantedBy(), grant.channel(), grant.requestId());
    }
}
