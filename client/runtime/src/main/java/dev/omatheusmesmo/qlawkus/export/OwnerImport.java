package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.cognition.UserProfile;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownUserProfileStore;

/** Fills the name and the profile of the owner, each one only while it is empty. */
@ApplicationScoped
class OwnerImport implements ImportPart {

    private final UserProfileStore profiles;

    @Inject
    OwnerImport(UserProfileStore profiles) {
        this.profiles = profiles;
    }

    @Override
    public String name() {
        return "owner";
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries) throws IOException {
        Optional<UserProfile> archived = entries.text("owner.md").map(MarkdownUserProfileStore::parse);
        if (archived.isEmpty()) {
            return List.of();
        }
        UserProfile loaded = profiles.load();
        UserProfile current = loaded == null ? new UserProfile() : loaded;
        List<ImportItem> items = new ArrayList<>();
        field("name", current.name, archived.get().name, UserProfile::rename).ifPresent(items::add);
        field("profile", current.profile, archived.get().profile, UserProfile::rewriteProfile).ifPresent(items::add);
        return items;
    }

    private interface Change {
        void apply(UserProfile owner, String value);
    }

    private Optional<ImportItem> field(String name, String current, String archived, Change change) {
        if (archived == null) {
            return Optional.empty();
        }
        if (current == null || current.isBlank()) {
            return Optional.of(ImportItem.add(name, () -> save(archived, change)));
        }
        return Optional.of(current.strip().equals(archived.strip()) ? ImportItem.unchanged(name)
                : ImportItem.skip(name, "the owner already has another one here"));
    }

    private void save(String value, Change change) {
        UserProfile loaded = profiles.load();
        UserProfile owner = loaded == null ? new UserProfile() : loaded;
        change.apply(owner, value);
        profiles.save(owner);
    }
}
