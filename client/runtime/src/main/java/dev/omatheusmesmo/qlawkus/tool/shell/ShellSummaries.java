package dev.omatheusmesmo.qlawkus.tool.shell;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/**
 * How the gated shell, background job, skill script and file calls read on an approval card. A command is shown because it
 * is what the owner is approving; a script's arguments are not.
 */
final class ShellSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("runCommand", args -> new ApprovalEffect("Approve running a command?",
                    "Run " + ApprovalText.quoted(args, "command", "a command") + " in "
                            + ApprovalText.plain(args, "workdir", "the workspace"),
                    "Run", "Don't run"),
                    args -> new ApprovalEffect("Aprovar a execução de um comando?",
                            "Executar " + ApprovalText.quoted(args, "command", "um comando")
                                    + " na pasta " + ApprovalText.plain(args, "workdir", "do workspace"),
                            "Executar", "Não executar"))
            .tool("startJob", args -> new ApprovalEffect("Approve starting a background job?",
                    "Run " + ApprovalText.quoted(args, "command", "a command") + " in "
                            + ApprovalText.plain(args, "workdir", "the workspace") + " in the background",
                    "Start", "Don't start"),
                    args -> new ApprovalEffect("Aprovar o início de um job em segundo plano?",
                            "Executar " + ApprovalText.quoted(args, "command", "um comando")
                                    + " na pasta " + ApprovalText.plain(args, "workdir", "do workspace") + " em segundo plano",
                            "Iniciar", "Não iniciar"))
            .tool("runInstalledSkillScript", ShellSummaries::skillScript, ShellSummaries::skillScriptInPortuguese)
            .tool("runSkillScript", ShellSummaries::skillScript, ShellSummaries::skillScriptInPortuguese)
            .tool("applyPatch", args -> new ApprovalEffect("Approve applying a workspace patch?",
                    "Apply a multi-file patch to the workspace files", "Apply", "Don't apply"),
                    args -> new ApprovalEffect("Aprovar a aplicação de um patch no workspace?",
                            "Aplicar um patch em vários arquivos do workspace",
                            "Aplicar", "Não aplicar"))
            .tool("deleteFile", args -> new ApprovalEffect("Approve deleting a file?",
                    "Delete the file " + ApprovalText.quoted(args, "path", "a file") + " in the workspace",
                    "Delete", "Keep"),
                    args -> new ApprovalEffect("Aprovar a exclusão de um arquivo?",
                            "Excluir o arquivo " + ApprovalText.quoted(args, "path", "sem nome") + " no workspace",
                            "Excluir", "Manter"))
            .build();

    private ShellSummaries() {
    }

    private static ApprovalEffect skillScript(JsonNode args) {
        return new ApprovalEffect("Approve running a skill script?",
                "Run the script " + ApprovalText.quoted(args, "script", "a script") + " of the skill "
                        + ApprovalText.quoted(args, "skill", "a skill"),
                "Run", "Don't run");
    }

    private static ApprovalEffect skillScriptInPortuguese(JsonNode args) {
        return new ApprovalEffect("Aprovar a execução de um script de skill?",
                "Executar o script " + ApprovalText.quoted(args, "script", "sem nome") + " da skill "
                        + ApprovalText.quoted(args, "skill", "sem nome"),
                "Executar", "Não executar");
    }
}
