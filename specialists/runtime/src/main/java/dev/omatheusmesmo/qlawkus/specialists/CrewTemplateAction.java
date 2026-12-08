package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.OwnerAction;

/**
 * Carries a proposed crew template draft until the owner decides it. The approval service calls {@link #run}
 * only after the owner approves; this is not a tool, so the model cannot invoke it directly.
 */
@ApplicationScoped
public class CrewTemplateAction implements OwnerAction {

    public static final String NAME = PREFIX + "crew-template";

    private final CrewTemplateService templates;

    @Inject
    public CrewTemplateAction(CrewTemplateService templates) {
        this.templates = templates;
    }

    @Override
    public String name() {
        return NAME;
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
}
