package dev.omatheusmesmo.qlawkus.brand;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Every surface renders the status marks through {@link BrandMarks}, so a state reads the same on every
 * platform. A raw mark literal, or its unicode escape, in an adapter would let one surface drift from the rest.
 */
class BrandMarkLiteralTest {

    private static final List<String> MARKS = List.of(
            BrandMarks.WORKING, BrandMarks.DONE, BrandMarks.NEEDS_YOU, BrandMarks.FAILED, BrandMarks.WAITING);
    private static final List<Path> ADAPTER_ROOTS = List.of(Path.of("../../messaging"), Path.of("../../console"));
    private static final String MAIN_JAVA = File.separator + "src" + File.separator + "main" + File.separator + "java"
            + File.separator;

    @Test
    void onlyBrandMarksWritesAMarkLiteral() throws IOException {
        List<Path> sources = adapterSources();
        assertFalse(sources.isEmpty(), "no adapter sources found, so the scan would pass without checking anything");

        List<String> offenders = new ArrayList<>();
        for (Path source : sources) {
            if (writesAMark(Files.readString(source))) {
                offenders.add(source.toString());
            }
        }
        assertTrue(offenders.isEmpty(), "use BrandMarks instead of a raw mark literal in: " + offenders);
    }

    private static boolean writesAMark(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return MARKS.stream().anyMatch(mark -> text.contains(mark) || lowered.contains(unicodeEscape(mark)));
    }

    private static String unicodeEscape(String mark) {
        return String.format("\\u%04x", mark.codePointAt(0));
    }

    private static List<Path> adapterSources() throws IOException {
        List<Path> sources = new ArrayList<>();
        for (Path root : ADAPTER_ROOTS) {
            try (Stream<Path> files = Files.walk(root)) {
                files.filter(Files::isRegularFile)
                        .filter(file -> file.toString().endsWith(".java"))
                        .filter(file -> file.toString().contains(MAIN_JAVA))
                        .filter(file -> !file.getFileName().toString().equals("BrandMarks.java"))
                        .forEach(sources::add);
            }
        }
        return sources;
    }
}
