package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.OwnerAction;
import dev.omatheusmesmo.qlawkus.card.CardLanguage;

/**
 * Carries a proposed crew template draft until the owner decides it. The approval service calls {@link #run}
 * only after the owner approves; this is not a tool, so the model cannot invoke it directly.
 */
@ApplicationScoped
public class CrewTemplateAction implements OwnerAction {

    public static final String ACTION_NAME = PREFIX + "crew-template";

    private final CrewTemplateService templates;

    @Inject
    public CrewTemplateAction(CrewTemplateService templates) {
        this.templates = templates;
    }

    @Override
    public String name() {
        return ACTION_NAME;
    }

    @Override
    public String run(ApprovalRequest request) {
        return templates.confirmProposed(request);
    }

    @Override
    public Optional<ApprovalEffect> describe(ApprovalRequest request) {
        return Optional.of(
                new ApprovalEffect("Confirm crew template?", request.preview(), "Confirm", "Keep as draft"));
    }

    @Override
    public Optional<ApprovalEffect> describe(ApprovalRequest request, String language) {
        return CardLanguage.isPortuguese(language)
                ? Optional.of(new ApprovalEffect("Confirmar o modelo de crew?", request.preview(), "Confirmar",
                        "Manter como rascunho"))
                : describe(request);
    }
}
