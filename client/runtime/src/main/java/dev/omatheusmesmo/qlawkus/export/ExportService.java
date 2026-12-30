package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.omatheusmesmo.qlawkus.config.CognitionConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.arc.All;
import io.quarkus.logging.Log;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Writes the state of the agent as one archive. Nothing is locked, so a turn is never held up: each part is whole, and
 * two parts can be of slightly different moments. The manifest is the last entry, because the response has started when
 * a part fails: an archive without one is not complete.
 */
@ApplicationScoped
public class ExportService {

    public static final int FORMAT_VERSION = 1;
    public static final String MANIFEST = "manifest.json";

    private static final JsonMapper JSON = JsonMapper.shared();

    private final List<ExportPart> parts;
    private final InstanceSecrets secrets;
    private final SecretRedactor redactor;
    private final CognitionConfig cognition;
    private final String version;

    @Inject
    ExportService(@All List<ExportPart> parts, InstanceSecrets secrets, SecretRedactor redactor, CognitionConfig cognition,
            @ConfigProperty(name = "quarkus.application.version", defaultValue = "unknown") String version) {
        this.parts = parts.stream().sorted(Comparator.comparing(ExportPart::name)).toList();
        this.secrets = secrets;
        this.redactor = redactor;
        this.cognition = cognition;
        this.version = version;
    }

    /** The parts that are left out unless they are named. */
    public Set<String> onlyWhenAsked() {
        return parts.stream().filter(ExportPart::onlyWhenAsked).map(ExportPart::name).collect(Collectors.toSet());
    }

    /**
     * @param included the parts to add to the ones that are always there
     */
    public void write(OutputStream out, Collection<String> included) throws IOException {
        Map<String, String> known = secrets.byName();
        ZipOutputStream zip = new ZipOutputStream(out);
        ObjectNode manifest = JSON.createObjectNode();
        manifest.put("formatVersion", FORMAT_VERSION);
        manifest.put("qlawkusVersion", version);
        manifest.put("backend", cognition.backend().name().toLowerCase(Locale.ROOT));
        manifest.put("createdAt", Instant.now().toString());
        ArrayNode written = manifest.putArray("parts");
        List<String> masked = new ArrayList<>();
        List<String> leftOut = new ArrayList<>();
        for (ExportPart part : parts) {
            if (part.onlyWhenAsked() && !included.contains(part.name())) {
                continue;
            }
            Instant readAt = Instant.now();
            ZipExportSink sink = new ZipExportSink(zip, part.name(), text -> redactor.redactWith(text, known.values()));
            part.write(sink);
            written.addObject().put("name", part.name()).put("entries", sink.entries()).put("readAt", readAt.toString());
            masked.addAll(sink.masked());
            leftOut.addAll(sink.leftOut());
        }
        known.keySet().forEach(manifest.putArray("secretSettings")::add);
        masked.forEach(manifest.putArray("masked")::add);
        leftOut.forEach(manifest.putArray("leftOut")::add);
        zip.putNextEntry(new ZipEntry(MANIFEST));
        zip.write(JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
        zip.closeEntry();
        zip.finish();
        Log.infof("Exported the state of the agent: %d parts, %d entries with a masked secret, %d entries left out",
                written.size(), masked.size(), leftOut.size());
    }
}
