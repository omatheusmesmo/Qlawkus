package dev.omatheusmesmo.qlawkus.approval;

import java.time.Duration;

import dev.omatheusmesmo.qlawkus.card.CardLanguage;

/**
 * The words code puts on an approval card, in the language of the conversation the call was raised in: Portuguese
 * or English. Any other language, or none, reads English. The commands and the payloads of the buttons are never
 * translated here, and neither is the text a tool's own summary supplies: the summary is asked for its own language.
 */
final class ApprovalMessages {

    private static final ApprovalMessages IN_ENGLISH = new ApprovalMessages(false);
    private static final ApprovalMessages IN_PORTUGUESE = new ApprovalMessages(true);

    private final boolean portuguese;

    private ApprovalMessages(boolean portuguese) {
        this.portuguese = portuguese;
    }

    static ApprovalMessages of(String language) {
        return CardLanguage.isPortuguese(language) ? IN_PORTUGUESE : IN_ENGLISH;
    }

    String genericTitle() {
        return portuguese ? "Aprovação necessária" : "Approval needed";
    }

    String run(String toolName) {
        return (portuguese ? "Executar " : "Run ") + toolName;
    }

    String expiresIn(String lifetime) {
        return (portuguese ? "Expira em " : "Expires in ") + lifetime;
    }

    String request() {
        return portuguese ? "Pedido" : "Request";
    }

    String approveLabel() {
        return portuguese ? "Aprovar" : ApprovalEffect.APPROVE;
    }

    String denyLabel() {
        return portuguese ? "Negar" : ApprovalEffect.DENY;
    }

    /** The label of the action that approves and grants for {@code lifetime}: whole hours as hours ("1 h"). */
    String grantLabel(Duration lifetime) {
        long hours = lifetime.toHours();
        String text = hours > 0 && lifetime.toMinutesPart() == 0 ? hours + " h" : lifetime(lifetime);
        return (portuguese ? "Permitir por " : "Allow for ") + text;
    }

    String batchTitle(int count) {
        return portuguese ? "Aprovar " + count + " ações?" : "Approve " + count + " actions?";
    }

    String approveAllLabel() {
        return portuguese ? "Aprovar tudo" : "Approve all";
    }

    String denyAllLabel() {
        return portuguese ? "Negar tudo" : "Deny all";
    }

    String requestCount(int count) {
        return count + (portuguese ? " pedidos" : " requests");
    }

    String askedByHeartbeat() {
        return portuguese ? "Solicitado pelo heartbeat" : "Asked by the heartbeat";
    }

    String askedByCrew() {
        return portuguese ? "Solicitado por um worker da crew" : "Asked by a crew worker";
    }

    String askedByTrigger() {
        return portuguese ? "Solicitado por um gatilho" : "Asked by a trigger";
    }

    String askedInChat() {
        return portuguese ? "Solicitado no chat" : "Asked in chat";
    }

    String heldByFloor() {
        return portuguese ? "Retido porque ninguém está acompanhando, então apagar e enviar esperam por você."
                : "Held because nobody is watching, so deleting and sending wait for you.";
    }

    String heldReadOnly() {
        return portuguese ? "Retido porque essa conversa só pode ler." : "Held because that conversation may only read.";
    }

    String heldUnclassified() {
        return portuguese ? "Retido porque a ferramenta não está classificada."
                : "Held because the tool is not classified.";
    }

    String heldUnattended() {
        return portuguese ? "Retido porque ninguém está acompanhando." : "Held because nobody is watching.";
    }

    String heldAfterReading(String tool) {
        String read = tool == null ? "" : " (" + tool + ")";
        return portuguese ? "Retido porque o agente leu conteúdo de fora" + read + " antes de pedir isto."
                : "Held because the agent read content from outside" + read + " before asking for this.";
    }

    String heldBecauseAgentAsked() {
        return portuguese ? "Retido porque o agente pediu para confirmar antes."
                : "Held because the agent asked to check with you first.";
    }

    String heldForSessionPair() {
        return portuguese ? "Retido porque essas duas sessões ainda não têm permissão para conversar."
                : "Held because these two sessions do not have a grant to message each other yet.";
    }

    String agentReason(String reason) {
        return (portuguese ? "Motivo do agente: " : "Agent's reason: ") + reason;
    }

    String ownerActionWaits() {
        return portuguese ? "Uma mudança como essa sempre espera por você." : "A change like this always waits for you.";
    }

    String heldByPermissions() {
        return portuguese ? "Retido pelas suas configurações de permissão." : "Held by your permission settings.";
    }

    String heldByApprovalSettings() {
        return portuguese ? "Retido pelas suas configurações de aprovação." : "Held by your approval settings.";
    }

    String outcome(ApprovalStatus status) {
        return switch (status) {
            case PENDING -> portuguese ? "Aguardando uma decisão." : "Waiting for a decision.";
            case APPROVED, EXECUTING -> portuguese ? "Aprovado, executando agora." : "Approved, running now.";
            case EXECUTED -> portuguese ? "Aprovado e concluído." : "Approved and done.";
            case DENIED -> portuguese ? "Negado, então nada foi executado." : "Denied, so nothing ran.";
            case FAILED -> portuguese ? "Não foi concluído." : "Did not complete.";
            case EXPIRED -> portuguese ? "Expirou sem decisão, então nada foi executado."
                    : "Expired without a decision, so nothing ran.";
            case NEEDS_REVIEW -> portuguese ? "Interrompido por uma reinicialização; confira se foi executado."
                    : "Interrupted by a restart; check whether it ran.";
            case CLOSED -> portuguese ? "Revisão encerrada; a chamada não foi executada de novo."
                    : "Review closed; the call was not run again.";
        };
    }

    String lifetime(Duration lifetime) {
        long minutes = Math.max(0, Math.round(lifetime.toSeconds() / 60.0));
        if (lifetime.toSeconds() < 60) {
            return portuguese ? "menos de um minuto" : "less than a minute";
        }
        if (minutes < 120) {
            return minutes + " min";
        }
        long hours = Math.round(minutes / 60.0);
        if (hours < 48) {
            return hours + " h";
        }
        return Math.round(hours / 24.0) + (portuguese ? " dias" : " days");
    }
}
