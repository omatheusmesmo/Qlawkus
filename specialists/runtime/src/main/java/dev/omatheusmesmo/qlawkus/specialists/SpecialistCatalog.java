package dev.omatheusmesmo.qlawkus.specialists;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.validation.Validator;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import tools.jackson.databind.ObjectMapper;

@ApplicationScoped
class SpecialistCatalog {

    private static final int MAX_ENTRIES = 24;
    private static final int MAX_FILE_BYTES = 1_024 * 1_024;
    private final Path catalog;
    private final ObjectMapper json;
    private final SpecialistsConfig config;
    private final SecretRedactor redactor;
    private final Validator validator;
    private final ShippedSpecialists shipped;

    @Inject
    SpecialistCatalog(AgentConfig agent, ObjectMapper json, SpecialistsConfig config, SecretRedactor redactor,
            Validator validator, ShippedSpecialists shipped) {
        this(Path.of(agent.state().root(), "specialists.json"), json, config, redactor, validator, shipped);
    }

    SpecialistCatalog(Path catalog, ObjectMapper json, SpecialistsConfig config, SecretRedactor redactor,
            Validator validator, ShippedSpecialists shipped) {
        this.catalog = catalog;
        this.json = json;
        this.config = config;
        this.redactor = redactor;
        this.validator = validator;
        this.shipped = shipped;
    }

    /** Names the owner's specialists that now stand in front of a shipped role of the same id. */
    void reportNamesakes(@Observes StartupEvent started) {
        if (shipped.all().isEmpty()) {
            return;
        }
        try {
            var namesakes = load().values().stream()
                    .filter(entry -> entry.shippedHash() == null && offered(entry.id()).isPresent())
                    .map(SpecialistDefinition::id).toList();
            if (!namesakes.isEmpty()) {
                Log.infof("Your own specialists are used instead of the shipped roles of the same name: %s",
                        String.join(", ", namesakes));
            }
        } catch (SpecialistProblem unavailable) {
            Log.debug("The specialist catalog could not be read at start");
        }
    }

    synchronized List<SpecialistDefinition> list() {
        return List.copyOf(merged(load()).values());
    }

    synchronized List<SpecialistView> views() {
        var owned = load();
        return merged(owned).values().stream().map(definition -> view(definition, owned)).toList();
    }

    synchronized SpecialistDefinition get(String id) {
        var definition = merged(load()).get(id);
        if (definition == null) {
            throw new SpecialistProblem(404, "That specialist does not exist. List the catalog for its ids.");
        }
        return definition;
    }

    List<SpecialistsConfig.Tier> models() {
        return config.allowedModels().stream().distinct().toList();
    }

    synchronized SpecialistView create(SpecialistDefinition definition) {
        validate(definition);
        var owned = load();
        if (merged(owned).containsKey(definition.id())) {
            throw new SpecialistProblem(409, "That specialist id already exists. List the catalog to reuse it.");
        }
        if (owned.keySet().stream().filter(id -> shipped.find(id).isEmpty()).count() >= MAX_ENTRIES) {
            throw new SpecialistProblem(409, "The catalog holds at most " + MAX_ENTRIES + " specialists of your own.");
        }
        return write(owned, definition.described(definition.description(), null));
    }

    /**
     * Saves an entry. For a shipped role this writes the owner's entry over it, and removes that entry again when
     * nothing in it differs from what is shipped.
     */
    synchronized SpecialistView update(SpecialistDefinition definition) {
        validate(definition);
        var owned = load();
        var role = offered(definition.id());
        if (role.isEmpty()) {
            var stored = owned.get(definition.id());
            if (stored == null) {
                throw new SpecialistProblem(404, "That specialist does not exist.");
            }
            return write(owned, definition.described(definition.description(), stored.shippedHash()));
        }
        String description = role.get().description().equals(definition.description()) ? null : definition.description();
        var override = definition.described(description, role.get().hash());
        if (completed(override, role.get()).equals(role.get().definition())) {
            if (owned.remove(definition.id()) != null) {
                persist(owned);
            }
            return view(role.get().definition(), owned);
        }
        return write(owned, override);
    }

    /** Removes an entry. Over a shipped role this brings the shipped one back, which itself can only be disabled. */
    synchronized void delete(String id) {
        var owned = load();
        if (owned.remove(id) == null) {
            throw offered(id).isPresent()
                    ? new SpecialistProblem(409, "A shipped specialist cannot be removed. Disable it.")
                    : new SpecialistProblem(404, "That specialist does not exist.");
        }
        persist(owned);
    }

    synchronized List<SpecialistDefinition> resolve(List<String> ids) {
        var definitions = merged(load());
        return ids.stream().map(id -> {
            var definition = requireEnabled(definitions, id);
            requireAllowed(definition.model());
            return definition;
        }).toList();
    }

    synchronized SpecialistDefinition resolveEnabled(String id) {
        return requireEnabled(merged(load()), id);
    }

    synchronized List<String> toolsOf(String id) {
        return offered(id).map(ShippedSpecialist::tools).orElse(List.of());
    }

    private static SpecialistDefinition requireEnabled(Map<String, SpecialistDefinition> definitions, String id) {
        var definition = definitions.get(id);
        if (definition == null || !definition.enabled()) {
            throw new SpecialistProblem(409, "Choose specialists that exist and are enabled.");
        }
        return definition;
    }

    private Optional<ShippedSpecialist> offered(String id) {
        return config.shipped().enabled() ? shipped.find(id) : Optional.empty();
    }

    private Map<String, SpecialistDefinition> merged(Map<String, SpecialistDefinition> owned) {
        var definitions = new TreeMap<String, SpecialistDefinition>();
        if (config.shipped().enabled()) {
            shipped.all().forEach(role -> definitions.put(role.id(), role.definition()));
        }
        owned.values().forEach(entry -> definitions.put(entry.id(),
                offered(entry.id()).map(role -> followsShipped(entry) ? followed(entry, role) : completed(entry, role))
                        .orElse(entry)));
        return definitions;
    }

    /** An entry whose own text is the shipped text it was saved against only switches it or picks its tier. */
    private static boolean followsShipped(SpecialistDefinition entry) {
        return ShippedSpecialist.hash(entry.instructions()).equals(entry.shippedHash());
    }

    private static SpecialistDefinition followed(SpecialistDefinition entry, ShippedSpecialist role) {
        return completed(new SpecialistDefinition(entry.id(), role.instructions(), entry.model(), entry.enabled(),
                entry.description(), null), role);
    }

    private static SpecialistDefinition completed(SpecialistDefinition entry, ShippedSpecialist role) {
        return entry.described(entry.description() == null ? role.description() : entry.description(), null);
    }

    private SpecialistView view(SpecialistDefinition definition, Map<String, SpecialistDefinition> owned) {
        var entry = owned.get(definition.id());
        var role = offered(definition.id());
        if (role.isEmpty()) {
            return SpecialistView.owned(definition);
        }
        if (entry == null) {
            return SpecialistView.shipped(definition, role.get(), SpecialistView.Origin.SHIPPED, false);
        }
        boolean shippedChanged = entry.shippedHash() != null && !followsShipped(entry)
                && !entry.shippedHash().equals(role.get().hash());
        return SpecialistView.shipped(definition, role.get(), SpecialistView.Origin.OVERRIDDEN, shippedChanged);
    }

    private SpecialistView write(Map<String, SpecialistDefinition> owned, SpecialistDefinition definition) {
        if (definition.enabled()) {
            requireAllowed(definition.model());
        }
        if (!followsShipped(definition)) {
            requireNoCredentials(definition.instructions());
        }
        if (definition.description() != null) {
            requireNoCredentials(definition.description());
        }
        owned.put(definition.id(), definition);
        persist(owned);
        return view(merged(owned).get(definition.id()), owned);
    }

    private void requireNoCredentials(String text) {
        if (!text.equals(redactor.redact(text)) || text.contains("PRIVATE KEY-----")) {
            throw SpecialistProblem.invalid("Specialist instructions must not contain credentials.");
        }
    }

    private void requireAllowed(SpecialistsConfig.Tier tier) {
        SpecialistsConfig.Tier.requirePermitted(config.allowedModels(), tier);
    }

    private void validate(SpecialistDefinition definition) {
        var violations = validator.validate(definition);
        if (!violations.isEmpty()) {
            var violation = violations.iterator().next();
            throw SpecialistProblem.invalid(violation.getPropertyPath() + " " + violation.getMessage() + ".");
        }
    }

    private Map<String, SpecialistDefinition> load() {
        var definitions = new TreeMap<String, SpecialistDefinition>();
        if (Files.notExists(catalog, LinkOption.NOFOLLOW_LINKS)) {
            return definitions;
        }
        try {
            if (!Files.isRegularFile(catalog, LinkOption.NOFOLLOW_LINKS) || Files.size(catalog) > MAX_FILE_BYTES) {
                throw new IOException("Invalid catalog file");
            }
            try (var input = Files.newInputStream(catalog, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
                if (bytes.length > MAX_FILE_BYTES) {
                    throw new IOException("Catalog exceeds byte budget");
                }
                SpecialistDefinition[] stored = json.readValue(bytes, SpecialistDefinition[].class);
                if (stored == null) {
                    throw new IOException("Empty catalog file");
                }
                for (SpecialistDefinition definition : stored) {
                    if (definition == null || !validator.validate(definition).isEmpty()
                            || definitions.putIfAbsent(definition.id(), definition) != null) {
                        throw new IOException("Invalid catalog entry");
                    }
                }
            }
            return definitions;
        } catch (IOException | RuntimeException failure) {
            Log.warnf("Specialist catalog read failed error=%s", failure.getClass().getSimpleName());
            throw SpecialistProblem.unavailable();
        }
    }

    private void persist(Map<String, SpecialistDefinition> definitions) {
        byte[] bytes = json.writeValueAsBytes(definitions.values());
        if (bytes.length > MAX_FILE_BYTES) {
            throw new SpecialistProblem(409, "The specialist catalog is full. Shorten or remove a specialist.");
        }
        try {
            Files.createDirectories(catalog.getParent());
            Path temporary = Files.createTempFile(catalog.getParent(), "specialists-", ".tmp");
            try {
                Files.write(temporary, bytes);
                Files.move(temporary, catalog, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException failure) {
            Log.warnf("Specialist catalog write failed error=%s", failure.getClass().getSimpleName());
            throw SpecialistProblem.unavailable();
        }
    }
}
