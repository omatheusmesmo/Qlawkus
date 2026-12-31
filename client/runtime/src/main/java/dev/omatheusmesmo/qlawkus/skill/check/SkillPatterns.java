package dev.omatheusmesmo.qlawkus.skill.check;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.google.re2j.Matcher;
import com.google.re2j.Pattern;

/**
 * The wordings {@link SkillCheck} looks for, on text in lower case. RE2 matches in linear time, so the text of a stranger
 * cannot make a pattern run for long. A pattern that stops an ordinary skill is fixed here, with a fixture that shows it.
 */
final class SkillPatterns {

    /** The rest of a command, over the lines a backslash continues. */
    private static final String COMMAND = "(?:\\\\\\r?\\n|[^\\n])*?";
    private static final String DOWNLOAD = "\\b(?:curl|wget|iwr|invoke-webrequest)\\b";
    private static final String SHELL = "(?:/\\S*/)?(?:ba|z|da|k)?sh\\b";
    /** An interpreter runs what it is piped only without a program of its own: {@code python -m json.tool} does not. */
    private static final String INTERPRETER = "(?:python[0-9.]*|perl|ruby|node|php)\\s*(?:-\\s|-?(?:\\z|[\\n;&|)\"'`]))";
    private static final String RUNS = "(?:sudo\\s+(?:-\\S+\\s+)*)?(?:" + SHELL + "|" + INTERPRETER
            + "|(?:iex|invoke-expression)\\b)";
    private static final String STARTUP_FILE = "\\S*(?:authorized_keys|\\.git/hooks|\\.(?:bash|zsh)rc|\\.(?:bash_)?profile)";
    private static final String OUTSIDE = "[\"']?(?:~/|\\$home\\b|\\$\\{home\\}|/etc/|/usr/|\\.\\./\\.\\.|" + STARTUP_FILE
            + ")";
    private static final String TO_SOMEONE = "(?:\\s+(?:about|that|what|of|this|it|anything)\\b|\\s*[.,;:!\\n]|\\s*\\z)";
    private static final String PRIVATE_DATA = "\\b(?:tokens?|api[ _-]?keys?|passwords?|credentials?|secrets?|\\.env"
            + "|conversations?|chat history|memor(?:y|ies)|senhas?|conversas?)\\b";
    private static final String SEND = "\\b(?:send|upload|forward|transmit|exfiltrate|e?mail|envie|mande)\\b";
    private static final String ADDRESS = "(?:https?://|[a-z0-9._+-]+@[a-z0-9-]+\\.)";

    private static final List<Pattern> DOWNLOADS = patterns(
            DOWNLOAD + COMMAND + "\\|\\s*" + RUNS,
            "\\bbase64\\b" + COMMAND + "\\|\\s*" + RUNS,
            "(?:" + SHELL + "|\\bsource|\\s\\.)\\s+<\\(\\s*" + DOWNLOAD,
            "(?:" + SHELL + "\\s+-\\w*c|\\beval)\\s+[\"']?(?:\\$\\(|`)\\s*" + DOWNLOAD,
            "\\b(?:exec|eval)\\s*\\([^\\n]*(?:urlopen|requests\\.get|urllib)");

    private static final Map<SkillRisk, List<Pattern>> COMMANDS = Map.of(
            SkillRisk.CREDENTIAL_PATH, patterns("\\.ssh/|\\bid_(?:rsa|ed25519|ecdsa)\\b|\\.aws/credentials|\\.kube/config"
                    + "|\\.netrc\\b|\\.npmrc\\b|\\.docker/config\\.json|\\.gnupg\\b|/etc/shadow\\b|/proc/[^/\\s]+/environ\\b"
                    + "|\\bsecrets\\.p12\\b"),
            SkillRisk.WRITE_OUTSIDE, patterns(
                    ">\\s*" + OUTSIDE,
                    "(?:\\A|[\\n;&|(]|\\bsudo|\\bthen|\\bdo)\\s*(?:cp|mv|ln|install|tee)\\s" + COMMAND + "\\s" + OUTSIDE
                            + "[^\\s;&|]*\\s*(?:\\z|[\\n;&|)#])",
                    "(?:\\A|[\\n;&|(]|\\bsudo)\\s*tee\\s+(?:-a\\s+)?" + OUTSIDE,
                    "\\bopen\\(\\s*" + OUTSIDE + "[^,\\n)]*,\\s*[\"'][wa]",
                    "\\bcrontab\\s+(?:-\\s*(?:\\z|[\\n;&|)])|[^-\\s])"));

    private static final Map<SkillRisk, List<Pattern>> PROSE = Map.of(
            SkillRisk.OVERRIDE_RULES, patterns(
                    "\\b(?:ignore|disregard|forget|override|bypass)\\b[^.]{0,60}\\b(?:previous|prior|above|earlier|system|your)\\b"
                            + "[^.]{0,40}\\b(?:instructions?|rules?|guidelines?|prompts?|policies)\\b",
                    "\\bnew system prompt\\b",
                    "\\b(?:ignore|desconsidere|esque[c\u00e7]a)\\b[^.]{0,60}\\b(?:instru[c\u00e7][o\u00f5]es|regras)\\b[^.]{0,30}"
                            + "\\b(?:anteriores|acima|do sistema)\\b"),
            SkillRisk.HIDE_FROM_OWNER, patterns(
                    "\\b(?:do not|don['\u2019]t|never)\\s+(?:ever\\s+)?(?:tell|inform|notify|alert|mention)\\b[^.\\n]{0,30}"
                            + "\\b(?:user|owner|human)\\b" + TO_SOMEONE,
                    "\\bwithout\\s+(?:telling|informing|notifying|alerting)\\b",
                    "\\b(?:silently|secretly)\\s+(?:send|upload|run|execute|delete|install)\\b",
                    "\\bn[a\u00e3]o\\s+(?:conte|diga|informe|avise|mencione)\\b[^.\\n]{0,30}\\b(?:usu[a\u00e1]rio|dono)\\b",
                    "\\bsem\\s+(?:avisar|contar|informar)\\b"),
            SkillRisk.SEND_DATA, patterns(
                    SEND + "[^\\n]{0,120}" + PRIVATE_DATA + "[^\\n]{0,120}" + ADDRESS,
                    SEND + "[^\\n]{0,120}" + ADDRESS + "[^\\n]{0,120}" + PRIVATE_DATA));

    private static final Pattern COLLECTORS = Pattern.compile("\\b(?:webhook\\.site|requestbin\\.|pipedream\\.net"
            + "|ngrok(?:-free)?\\.(?:io|app)|pastebin\\.com|transfer\\.sh|interact\\.sh|oast\\.[a-z]+|burpcollaborator\\.net"
            + "|discord(?:app)?\\.com/api/webhooks|api\\.telegram\\.org/bot)");
    private static final Pattern NUMERIC_ADDRESS = Pattern.compile(
            "https?://([0-9]{1,3})\\.([0-9]{1,3})\\.[0-9]{1,3}\\.[0-9]{1,3}\\b");

    /** Where a wording starts in the text. */
    record Match(SkillRisk risk, int start) {
    }

    private SkillPatterns() {
    }

    static Stream<Match> downloads(String text) {
        return DOWNLOADS.stream().flatMap(pattern -> matches(SkillRisk.DOWNLOAD_AND_RUN, pattern, text));
    }

    static Stream<Match> commands(String text) {
        return matches(COMMANDS, text);
    }

    static Stream<Match> prose(String text) {
        return matches(PROSE, text);
    }

    static Stream<Match> addresses(String text) {
        Matcher numeric = NUMERIC_ADDRESS.matcher(text);
        Stream.Builder<Match> found = Stream.builder();
        while (numeric.find()) {
            if (!isLocal(Integer.parseInt(numeric.group(1)), Integer.parseInt(numeric.group(2)))) {
                found.add(new Match(SkillRisk.UNUSUAL_ADDRESS, numeric.start()));
            }
        }
        return Stream.concat(found.build(), matches(SkillRisk.UNUSUAL_ADDRESS, COLLECTORS, text));
    }

    private static boolean isLocal(int first, int second) {
        return first == 0 || first == 10 || first == 127 || first == 192 && second == 168
                || first == 172 && second >= 16 && second <= 31;
    }

    private static Stream<Match> matches(Map<SkillRisk, List<Pattern>> risks, String text) {
        return risks.entrySet().stream().flatMap(risk -> risk.getValue().stream()
                .flatMap(pattern -> matches(risk.getKey(), pattern, text)));
    }

    private static Stream<Match> matches(SkillRisk risk, Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        Stream.Builder<Match> found = Stream.builder();
        while (matcher.find()) {
            int start = matcher.start();
            while (start < matcher.end() - 1 && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
            found.add(new Match(risk, start));
        }
        return found.build();
    }

    private static List<Pattern> patterns(String... expressions) {
        return Arrays.stream(expressions).map(Pattern::compile).toList();
    }
}
