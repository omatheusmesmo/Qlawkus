package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.OwnerAction;
import dev.omatheusmesmo.qlawkus.card.CardLanguage;

/** Carries a host the model asked for until the owner decides. */
@ApplicationScoped
public class EgressHostAction implements OwnerAction {

    public static final String ACTION_NAME = PREFIX + "egress-host";

    private final EgressHosts hosts;

    @Inject
    public EgressHostAction(EgressHosts hosts) {
        this.hosts = hosts;
    }

    @Override
    public String name() {
        return ACTION_NAME;
    }

    @Override
    public String run(ApprovalRequest request) {
        return hosts.applyApproved(request);
    }

    @Override
    public Optional<ApprovalEffect> describe(ApprovalRequest request) {
        return Optional.of(new ApprovalEffect("Let commands reach another host?", request.preview(), "Allow the host",
                "Keep it closed"));
    }

    @Override
    public Optional<ApprovalEffect> describe(ApprovalRequest request, String language) {
        return CardLanguage.isPortuguese(language)
                ? Optional.of(new ApprovalEffect("Deixar os comandos acessarem mais um host?", request.preview(),
                        "Liberar o host", "Manter fechado"))
                : describe(request);
    }
}
