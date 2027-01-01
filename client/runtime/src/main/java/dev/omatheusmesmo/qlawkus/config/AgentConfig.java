package dev.omatheusmesmo.qlawkus.config;

import java.time.Duration;
import java.util.List;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.agent")
public interface AgentConfig {

    /**
     * IANA timezone used to render the current date and time added to the last message of every request,
     * so the agent resolves relative expressions ("today", "tomorrow") against the owner's clock.
     */
    @WithDefault("America/Sao_Paulo")
    String timezone();

    /**
     * Idle time-to-live, in minutes, for the single shared conversation context across all channels.
     */
    @WithDefault("60")
    long contextTtlMinutes();

    /**
     * What happens to a session that has been idle past {@code context-ttl-minutes}.
     */
    SessionSettings session();

    /**
     * One shared conversation across every channel (the agent serves a single owner).
     */
    SharedContext sharedContext();

    /**
     * Discover tools on demand instead of sending the whole catalog with every model request.
     */
    ToolSearch toolSearch();

    interface ToolSearch {

        /**
         * Enable semantic tool discovery for the REST/streaming AI service. The declarative
         * messaging agent retains its full catalog until the Quarkus agentic integration supports it.
         * Uses the configured embedding model and adds a search round before a tool can be used.
         * Applied when the agent is created; restart after changing this property.
         */
        @WithDefault("false")
        boolean enabled();
    }

    /**
     * Send the rarely used tools only after the model asks for them.
     */
    Toolkits toolkits();

    interface Toolkits {

        /**
         * Leave the tools that are used once in a while (skill hub, MCP connections, crew templates and heartbeat)
         * out of the model request, and offer one tool that opens a kit of them for the conversation. Applies to the console,
         * REST and messaging. It saves tokens in every request, and costs one
         * more model call the first time that a kit is needed.
         */
        @WithDefault("true")
        boolean enabled();
    }

    /**
     * The {@code searchMemories} tool: explicit retrieval over long-term facts.
     */
    Memory memory();

    /**
     * The task ledger: what the tools of a running task did, kept by the program and shown to the model on every
     * round of a turn.
     */
    Ledger ledger();

    /**
     * Instant status answers ({@code /status} and live status phrases) served from program state without calling a
     * model.
     */
    Status status();

    /**
     * Periodic checkpoints written from the task ledger during long turns so compaction preserves task state without
     * extra model calls.
     */
    Checkpoint checkpoint();

    /**
     * What the program adds to a reply when the last build or test run of the conversation is still red.
     */
    Verification verification();

    /**
     * Plan mode: record non-read tool calls instead of executing them, then run them only after owner approval.
     */
    Plan plan();

    interface Plan {

        /**
         * How long a recorded plan waits for approval before expiring without running.
         */
        @WithDefault("30m")
        Duration expiry();

        /**
         * Maximum number of steps recorded in one plan. Further non-read calls are refused instead of recorded.
         */
        @WithDefault("30")
        int maxSteps();
    }

    interface Verification {

        /**
         * Whether a turn that ends while the conversation's last build or test run is failing gets a closing line
         * from the program: {@code Last verification still failing: <command>: <first failing line>.} The line is
         * written by the program after the model's text, so it does not depend on what the model said. The commands
         * that count as a verification are the ones in {@code qlawkus.agent.ledger.verification-commands}.
         */
        @WithDefault("true")
        boolean appendFailure();
    }

    interface Status {

        /**
         * Comma-separated list of natural-language phrases treated as {@code /status} while a turn is running for
         * that conversation. Matching is case-insensitive and ignores surrounding whitespace and trailing punctuation.
         * When no turn is running, these phrases go through as normal messages.
         */
        @WithDefault("what are you doing,what's the status,whats the status,status,status?,o que voce esta fazendo,"
                + "o que você está fazendo,como está,como esta")
        List<String> phrases();
    }

    interface Checkpoint {

        /**
         * Write a deterministic checkpoint from the task ledger every N tool rounds inside one turn and keep its
         * mandatory sections through owner compaction. Set to {@code 0} to disable periodic checkpoints.
         */
        @WithDefault("25")
        int everyRounds();
    }

    interface Ledger {

        /**
         * Whether to keep a task ledger per conversation, written from the tool events of its turns, and to append
         * it to the last message of every request to the model.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * Comma-separated list of tools whose {@code path} argument is a file read. The ledger keeps the path and a
         * hash of the result, never the content.
         */
        @WithDefault("readFile")
        List<String> readTools();

        /**
         * Comma-separated list of tools whose {@code path} argument is a file edit.
         */
        @WithDefault("writeFile,editFile,deleteFile")
        List<String> editTools();

        /**
         * Comma-separated list of tools that run a command. The command line is the {@code command} argument, or the
         * tool name followed by its arguments; the exit code is read from the {@code Exit code: N} line of the result,
         * or taken as {@code 1} when the tool failed.
         */
        @WithDefault("runCommand")
        List<String> commandTools();

        /**
         * Comma-separated list of command line prefixes that mark a command as a build or test run. A command is one
         * when any part of it (split on {@code &&}, {@code ||}, {@code ;} and {@code |}) starts with a prefix, and
         * the prefix is its kind: a failing run is cleared only by a later passing run of the same kind.
         */
        @WithDefault("mvn,./mvnw,mvnw,gradle,./gradlew,gradlew,npm test,npm run test,yarn test,pnpm test,pytest,"
                + "python -m pytest,go test,cargo test,make test")
        List<String> verificationCommands();

        /**
         * Maximum entries kept in each list of the ledger (files read, files edited, commands, created); the oldest
         * entry is dropped first.
         */
        @WithDefault("8")
        int maxEntries();

        /**
         * Maximum characters kept for each field of an entry (a path, a command line, a failing line, the request).
         */
        @WithDefault("200")
        int maxFieldChars();

        /**
         * Maximum characters of the rendered {@code <task-ledger>} block, about 400 tokens by default. Lines are
         * added by priority (request, last verification, files edited, commands, created, files read) until the
         * budget is reached.
         */
        @WithDefault("1600")
        int maxRenderChars();

        /**
         * Maximum conversations whose ledger is kept in memory; the least recently used is dropped first.
         */
        @WithDefault("256")
        int maxConversations();
    }

    /**
     * Active memory: query-relevant facts injected before every reply, with no tool call needed.
     */
    ActiveMemory activeMemory();

    /**
     * Archival of each message as a searchable transcript embedding ({@code source=transcript}).
     */
    TranscriptArchive transcriptArchive();

    /**
     * The {@code searchTranscripts} tool: retrieval over archived raw transcripts.
     */
    TranscriptSearch transcriptSearch();

    /**
     * Passive fact extraction: after each completed turn, mine durable facts from the
     * conversation and store them ({@code source=semantic-extractor}), on every channel.
     */
    SemanticExtractor semanticExtractor();

    /**
     * Markdown fact backend: where the agent's {@code .md} fact files and their embedding cache
     * live. Used only when {@code qlawkus.cognition.backend=markdown}.
     */
    Facts facts();

    /**
     * Markdown episodic backend: where the agent's dated journal {@code .md} files live. Used only
     * when {@code qlawkus.cognition.backend=markdown} or {@code hybrid}.
     */
    Episodic episodic();

    /**
     * Markdown working-memory backend: where the per-conversation chat logs live. Used only when
     * {@code qlawkus.cognition.backend=markdown}.
     */
    WorkingMemory workingMemory();

    /**
     * Markdown state backend: where the agent's persona ({@code soul.md}) and owner profile
     * ({@code owner.md}) files live. Used only when {@code qlawkus.cognition.backend=markdown}.
     */
    State state();

    interface WorkingMemory {

        /**
         * Directory holding the append-only per-conversation chat logs ({@code <memoryId>.jsonl}).
         * Defaults to a qlawkus-owned folder.
         */
        @WithDefault("${user.home}/.qlawkus/working-memory")
        String root();
    }

    interface State {

        /**
         * Directory holding the singleton persona ({@code soul.md}) and owner profile
         * ({@code owner.md}) files. Defaults to a qlawkus-owned folder, keeping them editable and
         * git-versionable.
         */
        @WithDefault("${user.home}/.qlawkus/state")
        String root();
    }

    interface Facts {

        /**
         * Directory holding the markdown fact files and the sibling embedding cache
         * ({@code .embeddings.json}). Defaults to a qlawkus-owned folder, keeping facts editable
         * and git-versionable.
         */
        @WithDefault("${user.home}/.qlawkus/facts")
        String root();

        /**
         * Maximum characters per embedding segment. Fact content longer than this is split into
         * overlapping segments before embedding, so a single fact never exceeds the embedding
         * model's token limit (for example 512 tokens for {@code nv-embedqa-e5-v5}). The budget is
         * expressed in characters because the model's tokenizer is not on the classpath; the
         * default is a conservative proxy for roughly 400 tokens. Raise it for prose-heavy content,
         * lower it if a denser tokenizer (code, URLs) still overflows.
         */
        @WithDefault("1200")
        int chunkMaxChars();

        /**
         * Character overlap between consecutive embedding segments, so a fact split across segments
         * keeps context at the boundaries. Should be a small fraction of {@link #chunkMaxChars()}.
         */
        @WithDefault("120")
        int chunkOverlapChars();
    }

    interface Episodic {

        /**
         * Directory holding the dated journal markdown files (one per day, {@code <date>.md}).
         * Defaults to a qlawkus-owned folder, keeping journals editable and git-versionable.
         */
        @WithDefault("${user.home}/.qlawkus/journals")
        String root();
    }

    interface SessionSettings {

        /**
         * Whether the main conversation outlives its own idle time. A persistent one is resumed by the next
         * message, which also has a summary written for the turns after it; an ephemeral one is archived and
         * starts blank, as it did before sessions existed.
         */
        @WithDefault("persistent")
        Lifetime mainLifetime();

        /**
         * The most tokens the summary written after a pause of a persistent session may take. The model is asked
         * for this length and gets extra room on top of it, so one that reasons first still has tokens to answer.
         */
        @WithDefault("1500")
        int summaryMaxTokens();

        /**
         * How long a closed persistent session record is kept before the same sweep that purges archives removes it.
         */
        @WithDefault("30")
        int closedRetentionDays();

        /**
         * How long a session waits for a reply after sending a message with {@code expectReply=true}.
         * When the time runs out without a reply, one note is left in the sender's mailbox and one line
         * is sent to the owner's chat.
         */
        @WithDefault("15m")
        Duration replyTimeout();
    }

    interface SharedContext {

        /**
         * Whether all channels share one conversation context. When false, each channel keeps its own.
         */
        @WithDefault("true")
        boolean enabled();
    }

    interface Memory {

        /**
         * Maximum number of facts returned by the {@code searchMemories} tool.
         */
        @WithDefault("10")
        int maxResults();

        /**
         * Minimum cosine score for a fact to be returned by the {@code searchMemories} tool.
         */
        @WithDefault("0.7")
        double minScore();

        /**
         * Maximum number of messages kept in the owner conversation's rolling working-memory window
         * when {@link #compaction()} is {@code off}.
         */
        @WithDefault("40")
        int maxMessages();

        /**
         * Controls whether non-crew (owner) conversations use automatic context compaction
         * ({@code on}, default) or fall back to the fixed {@link #maxMessages()} rolling window
         * ({@code off}).
         */
        @WithDefault("on")
        Compaction compaction();

        enum Compaction {
            ON,
            OFF
        }
    }

    interface ActiveMemory {

        /**
         * Whether to inject query-relevant facts into the prompt before each reply.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * Maximum number of facts injected per turn by active memory.
         */
        @WithDefault("5")
        int maxResults();

        /**
         * Minimum cosine score for a fact to be injected by active memory.
         */
        @WithDefault("0.7")
        double minScore();

        /**
         * How many facts a turn, or a {@code searchMemories} call, gets while the lookup fails because the embedding
         * model is down. They are chosen by the words they share with the question and by how new they are, which is
         * less precise, so there are more of them than {@link #maxResults()}. {@code 0} recalls nothing instead.
         */
        @WithDefault("20")
        int outageResults();
    }

    interface TranscriptArchive {

        /**
         * Whether each user and AI message is archived as a searchable transcript embedding.
         */
        @WithDefault("true")
        boolean enabled();
    }

    interface SemanticExtractor {

        /**
         * Whether to mine durable facts from each completed conversation turn.
         */
        @WithDefault("true")
        boolean enabled();
    }

    interface TranscriptSearch {

        /**
         * Maximum number of transcript excerpts returned by the {@code searchTranscripts} tool.
         */
        @WithDefault("5")
        int maxResults();

        /**
         * Minimum cosine score for a transcript excerpt to be returned by the {@code searchTranscripts} tool.
         */
        @WithDefault("0.7")
        double minScore();
    }
}
