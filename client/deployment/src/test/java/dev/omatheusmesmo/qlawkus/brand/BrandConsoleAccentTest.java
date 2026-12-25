package dev.omatheusmesmo.qlawkus.brand;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.BrandConfig;
import io.smallrye.config.WithDefault;

/**
 * The console keeps its own CSS tokens, so its accent is a second copy of {@code qlawkus.brand.accent}. Every
 * {@code --accent} declaration in the console stylesheet must equal the default accent, or the console and the
 * chat surfaces drift apart.
 */
class BrandConsoleAccentTest {

    private static final Path CONSOLE_CSS = Path
            .of("../../console/runtime/src/main/resources/META-INF/resources/console/app.css");
    private static final Pattern ACCENT_DECLARATION = Pattern.compile("(?m)^\\s*+--accent\\s*+:\\s*+([^;]++);");

    @Test
    void everyConsoleAccentDeclarationMatchesTheDefaultBrandAccent() throws IOException, NoSuchMethodException {
        String defaultAccent = defaultAccent();
        Matcher declarations = ACCENT_DECLARATION.matcher(Files.readString(CONSOLE_CSS));

        int seen = 0;
        while (declarations.find()) {
            seen++;
            String declared = declarations.group(1).trim();
            assertTrue(declared.equalsIgnoreCase(defaultAccent),
                    "console --accent is " + declared + " but qlawkus.brand.accent defaults to " + defaultAccent);
        }
        assertFalse(seen == 0, "no --accent declaration found in " + CONSOLE_CSS);
    }

    private static String defaultAccent() throws NoSuchMethodException {
        Method accent = BrandConfig.class.getMethod("accent");
        return accent.getAnnotation(WithDefault.class).value();
    }
}
