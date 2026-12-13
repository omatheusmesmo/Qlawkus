package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the pull request and issue URLs a successful {@code gh pr create} or {@code gh issue create} printed. The
 * broker calls it with the arguments it ran and the output it returns, so only a command that really created an
 * item counts: a help request, a failed command and any other subcommand yield nothing.
 */
public final class GitHubCreatedItems {

    private static final Pattern CREATED_URL = Pattern.compile("https://\\S+?/(?:pull|issues)/\\d+");
    private static final Set<String> HELP_FLAGS = Set.of("--help", "-h");

    private GitHubCreatedItems() {
    }

    /**
     * The distinct URLs of the items a {@code gh} command created, oldest first, from its arguments (without the
     * {@code gh} itself), exit code and standard output.
     */
    public static List<String> from(List<String> arguments, int exitCode, String stdout) {
        if (exitCode != 0 || !createsItem(arguments)) {
            return List.of();
        }
        Set<String> urls = new LinkedHashSet<>();
        Matcher matcher = CREATED_URL.matcher(stdout == null ? "" : stdout);
        while (matcher.find()) {
            urls.add(matcher.group());
        }
        return List.copyOf(urls);
    }

    private static boolean createsItem(List<String> arguments) {
        if (arguments.stream().anyMatch(HELP_FLAGS::contains)) {
            return false;
        }
        int index = skipGlobalRepoFlag(arguments);
        return index + 1 < arguments.size()
                && (arguments.get(index).equals("pr") || arguments.get(index).equals("issue"))
                && arguments.get(index + 1).equals("create");
    }

    private static int skipGlobalRepoFlag(List<String> arguments) {
        int index = 0;
        while (index < arguments.size()) {
            String argument = arguments.get(index);
            if (argument.equals("-R") || argument.equals("--repo")) {
                index += 2;
            } else if (argument.startsWith("--repo=") || argument.startsWith("-R") && argument.length() > 2) {
                index += 1;
            } else {
                break;
            }
        }
        return index;
    }
}
