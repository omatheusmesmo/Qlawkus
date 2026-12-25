package dev.omatheusmesmo.qlawkus.permission;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.OwnerAction;
import dev.omatheusmesmo.qlawkus.card.CardLanguage;

/**
 * Carries a loosening that a chat sender asked for until the owner decides it. The approval service
 * calls {@link #run} only for a request the owner approved; this is not a tool, so it is never in the
 * catalog the model sees and nothing the model writes can name it.
 */
@ApplicationScoped
public class PermissionChangeAction implements OwnerAction {

    public static final String ACTION_NAME = PREFIX + "permissions";

    private final PermissionService permissions;

    @Inject
    public PermissionChangeAction(PermissionService permissions) {
        this.permissions = permissions;
    }

    @Override
    public String name() {
        return ACTION_NAME;
    }

    @Override
    public String run(ApprovalRequest request) {
        return permissions.applyApproved(request);
    }

    @Override
    public Optional<ApprovalEffect> describe(ApprovalRequest request) {
        return Optional.of(new ApprovalEffect("Approve a permission change?", request.preview(), "Apply",
                "Don't change"));
    }

    @Override
    public Optional<ApprovalEffect> describe(ApprovalRequest request, String language) {
        return CardLanguage.isPortuguese(language)
                ? Optional.of(new ApprovalEffect("Aprovar uma mudança de permissão?", request.preview(), "Aplicar",
                        "Não mudar"))
                : describe(request);
    }
}
