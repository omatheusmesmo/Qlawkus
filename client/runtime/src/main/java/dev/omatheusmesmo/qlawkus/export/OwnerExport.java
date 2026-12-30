package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.cognition.UserProfile;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownUserProfileStore;

@ApplicationScoped
class OwnerExport implements ExportPart {

    private final UserProfileStore profiles;

    @Inject
    OwnerExport(UserProfileStore profiles) {
        this.profiles = profiles;
    }

    @Override
    public String name() {
        return "owner";
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        UserProfile owner = profiles.load();
        if (owner != null && (owner.name != null || owner.profile != null)) {
            sink.text("owner.md", MarkdownUserProfileStore.render(owner));
        }
    }
}
