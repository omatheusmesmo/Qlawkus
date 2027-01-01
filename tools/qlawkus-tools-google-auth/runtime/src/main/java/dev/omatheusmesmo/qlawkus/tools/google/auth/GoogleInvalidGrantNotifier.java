package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.quarkus.logging.Log;

/**
 * Sends a single re-authorization notice to the owner's chat when Google rejects token renewal with
 * {@code invalid_grant}, carrying a fresh consent link and paste-back instructions without reviving
 * finished crew conversations.
 */
@ApplicationScoped
public class GoogleInvalidGrantNotifier {

    private final Instance<GoogleAuthorizationUrls> authorizationUrlsInstance;
    private final Instance<OwnerChatDirectory> ownerChatsInstance;
    private final Instance<GoogleAuthDeliveryContext> deliveryContextInstance;
    private final Event<WorkflowResultReadyEvent> results;

    @Inject
    public GoogleInvalidGrantNotifier(Instance<GoogleAuthorizationUrls> authorizationUrlsInstance,
            Instance<OwnerChatDirectory> ownerChatsInstance, Instance<GoogleAuthDeliveryContext> deliveryContextInstance,
            Event<WorkflowResultReadyEvent> results) {
        this.authorizationUrlsInstance = authorizationUrlsInstance;
        this.ownerChatsInstance = ownerChatsInstance;
        this.deliveryContextInstance = deliveryContextInstance;
        this.results = results;
    }

    public boolean notifyOwner() {
        if (authorizationUrlsInstance == null || authorizationUrlsInstance.isUnsatisfied()) {
            return false;
        }
        GoogleAuthorizationUrls urls = authorizationUrlsInstance.get();
        if (!urls.clientConfigured()) {
            Log.warn("GoogleInvalidGrantNotifier: cannot send re-authorization notice because OAuth client is not configured.");
            return false;
        }

        Target target = resolveTarget();
        if (target == null) {
            Log.debug("GoogleInvalidGrantNotifier: no owner chat destination available for invalid_grant notice");
            return false;
        }

        String consentUrl = urls.issue(target.memoryId(), target.providerId(), target.chatId());
        String notice = "Google authorization expired or was revoked (invalid_grant). "
                + "Please re-authorize access using this link:\n\n"
                + consentUrl
                + "\n\n" + GoogleAuthorizationUrls.LINK_LIFETIME
                + " After signing in and approving permissions, if the page does not load, copy the address "
                + "your browser ended on and paste it here in this chat, or into the Google step of the console.";
        results.fireAsync(
                new WorkflowResultReadyEvent(MessageOrigin.AUTH_NOTICE, target.providerId(), target.chatId(), notice));
        Log.warn("GoogleInvalidGrantNotifier: sent invalid_grant re-authorization notice to owner chat");
        return true;
    }

    private Target resolveTarget() {
        if (deliveryContextInstance != null && !deliveryContextInstance.isUnsatisfied()) {
            GoogleAuthDeliveryContext ctx = deliveryContextInstance.get();
            if (ctx.hasDeliveryInfo() && !ConversationId.isUnattended(ctx.memoryId())) {
                return new Target(ctx.memoryId(), ctx.providerId(), ctx.chatId());
            }
        }
        if (ownerChatsInstance == null || ownerChatsInstance.isUnsatisfied()) {
            return null;
        }
        Optional<OwnerChat> recent = ownerChatsInstance.get().mostRecent();
        return recent.map(chat -> new Target(null, chat.providerId(), chat.chatId())).orElse(null);
    }

    private record Target(String memoryId, String providerId, String chatId) {
    }
}
