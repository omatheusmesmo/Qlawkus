package dev.omatheusmesmo.qlawkus.tools.skillhub;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated Skill Hub calls read on an approval card. The text of a skill is never part of it. */
final class SkillHubSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("installSkill", args -> new ApprovalEffect("Approve installing a skill?",
                    "Install the skill " + ApprovalText.quoted(args, "source", "a skill"), "Install",
                    "Don't install"),
                    args -> new ApprovalEffect("Aprovar a instalação de uma skill?",
                            "Instalar a skill " + ApprovalText.quoted(args, "source", "sem nome"),
                            "Instalar", "Não instalar"))
            .tool("installSkillFromText", args -> new ApprovalEffect("Approve installing a skill?",
                    "Install a skill from pasted text", "Install", "Don't install"),
                    args -> new ApprovalEffect("Aprovar a instalação de uma skill?",
                            "Instalar uma skill a partir de um texto colado",
                            "Instalar", "Não instalar"))
            .tool("installSkillsFromSource", args -> new ApprovalEffect("Approve installing skills?",
                    "Install the skills " + ApprovalText.quoted(args, "skills", "some skills") + " from "
                            + ApprovalText.quoted(args, "source", "a source"),
                    "Install", "Don't install"),
                    args -> new ApprovalEffect("Aprovar a instalação de skills?",
                            "Instalar as skills " + ApprovalText.quoted(args, "skills", "escolhidas") + " de "
                                    + ApprovalText.quoted(args, "source", "uma fonte"),
                            "Instalar", "Não instalar"))
            .tool("updateSkill", args -> new ApprovalEffect("Approve updating a skill?",
                    "Update the skill " + ApprovalText.quoted(args, "name", "a skill") + " from its source",
                    "Update", "Don't update"),
                    args -> new ApprovalEffect("Aprovar a atualização de uma skill?",
                            "Atualizar a skill " + ApprovalText.quoted(args, "name", "sem nome") + " a partir da origem",
                            "Atualizar", "Não atualizar"))
            .tool("publishSkill", args -> new ApprovalEffect("Approve publishing a skill?",
                    "Publish the skill " + ApprovalText.quoted(args, "name", "a skill") + " to the hub", "Publish",
                    "Don't publish"),
                    args -> new ApprovalEffect("Aprovar a publicação de uma skill?",
                            "Publicar a skill " + ApprovalText.quoted(args, "name", "sem nome") + " no hub",
                            "Publicar", "Não publicar"))
            .build();

    private SkillHubSummaries() {
    }
}
