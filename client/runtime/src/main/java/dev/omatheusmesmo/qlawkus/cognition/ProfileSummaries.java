package dev.omatheusmesmo.qlawkus.cognition;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated changes to the owner profile and to the agent itself read on an approval card. */
final class ProfileSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("updateUserProfile",
                    args -> change("your profile", ApprovalText.whole(args, "profile", "a new text")),
                    args -> portugueseChange("do seu perfil", ApprovalText.whole(args, "profile", "um novo texto")))
            .tool("updateOwnerName",
                    args -> change("your name", ApprovalText.whole(args, "name", "a new name")),
                    args -> portugueseChange("do seu nome", ApprovalText.whole(args, "name", "um novo nome")))
            .tool("updateCurrentState",
                    args -> change("the agent's current state", ApprovalText.whole(args, "newState", "a new text")),
                    args -> portugueseChange("do estado atual do agente",
                            ApprovalText.whole(args, "newState", "um novo texto")))
            .tool("updateCoreIdentity",
                    args -> change("the agent's identity", ApprovalText.whole(args, "newCoreIdentity", "a new text")),
                    args -> portugueseChange("da identidade do agente",
                            ApprovalText.whole(args, "newCoreIdentity", "um novo texto")))
            .tool("updateName",
                    args -> change("the agent's name", ApprovalText.whole(args, "newName", "a new name")),
                    args -> portugueseChange("do nome do agente", ApprovalText.whole(args, "newName", "um novo nome")))
            .build();

    private ProfileSummaries() {
    }

    private static ApprovalEffect change(String what, String to) {
        return new ApprovalEffect("Approve changing " + what + "?", "Change it to " + to, "Change", "Keep");
    }

    private static ApprovalEffect portugueseChange(String what, String to) {
        return new ApprovalEffect("Aprovar a mudança " + what + "?", "Mudar para " + to, "Mudar", "Manter");
    }
}
