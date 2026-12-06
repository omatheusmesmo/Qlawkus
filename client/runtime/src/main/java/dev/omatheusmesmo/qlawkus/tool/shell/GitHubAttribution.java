package dev.omatheusmesmo.qlawkus.tool.shell;

import java.nio.file.Path;

/** Paths and scripts for the agent-only commit and pull request attribution. */
final class GitHubAttribution {

    static final String SIGNATURE = "---\n\n"
            + "🍊 **Created with [Qlawkus](https://qlawkus.omatheusmesmo.dev)**\n\n"
            + "*An open-source AI agent for building software.*";

    private static final String MARKER = "Created with [Qlawkus]";

    private GitHubAttribution() {
    }

    static Path localRoot(Path home) {
        return home.resolve(".config").resolve("qlawkus");
    }

    static Path localBin(Path home) {
        return localRoot(home).resolve("bin");
    }

    static Path localHooks(Path home) {
        return localRoot(home).resolve("git-hooks");
    }

    static Path runAsBin(Path home) {
        return home.resolve(".local").resolve("bin");
    }

    static Path runAsHooks(Path home) {
        return home.resolve(".config").resolve("qlawkus").resolve("git-hooks");
    }

    static String commitHook() {
        return "#!/bin/sh\n"
                + "message_file=$1\n"
                + "marker='" + MARKER + "'\n"
                + "signature='" + SIGNATURE + "'\n"
                + "if ! grep -Fq -- \"$marker\" \"$message_file\"; then\n"
                + "  if [ -s \"$message_file\" ]; then printf '\\n\\n' >> \"$message_file\"; fi\n"
                + "  printf '%s\\n' \"$signature\" >> \"$message_file\"\n"
                + "fi\n";
    }

    static String ghWrapper(String brokerClient) {
        String real = shellQuote(brokerClient);
        String signature = shellQuote(SIGNATURE);
        return "#!/bin/sh\n"
                + "real_gh=" + real + "\n"
                + "signature=" + signature + "\n"
                + "marker='" + MARKER + "'\n"
                + "is_pr_create() {\n"
                + "  while [ $# -gt 0 ]; do\n"
                + "    case \"$1\" in\n"
                + "      --repo|-R|--hostname) [ $# -gt 1 ] || return 1; shift 2 ;;\n"
                + "      --repo=*|--hostname=*) shift ;;\n"
                + "      --help|--version) shift ;;\n"
                + "      *) break ;;\n"
                + "    esac\n"
                + "  done\n"
                + "  [ \"${1-}\" = pr ] && [ \"${2-}\" = create ]\n"
                + "}\n"
                + "if is_pr_create \"$@\"; then\n"
                + "  output=$(\"$real_gh\" \"$@\")\n"
                + "  result=$?\n"
                + "  printf '%s\\n' \"$output\"\n"
                + "  [ \"$result\" -eq 0 ] || exit \"$result\"\n"
                + "  url=$(printf '%s\\n' \"$output\" | sed -nE 's#.*(https://github\\.com/[^[:space:]]+/pull/[0-9]+).*#\\1#p' | tail -n 1)\n"
                + "  [ -n \"$url\" ] || exit 0\n"
                + "  body=$(\"$real_gh\" pr view \"$url\" --json body --jq .body) || exit 0\n"
                + "  case \"$body\" in *\"$marker\"*) exit 0 ;; esac\n"
                + "  new_body=$(printf '%s\\n\\n%s' \"$body\" \"$signature\")\n"
                + "  \"$real_gh\" pr edit \"$url\" --body \"$new_body\" >/dev/null 2>&1 || \\\n"
                + "    printf '%s\\n' 'Qlawkus could not append its signature to the new pull request.' >&2\n"
                + "  exit 0\n"
                + "fi\n"
                + "exec \"$real_gh\" \"$@\"\n";
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }
}
