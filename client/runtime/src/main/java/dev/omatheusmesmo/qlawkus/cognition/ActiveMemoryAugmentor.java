package dev.omatheusmesmo.qlawkus.cognition;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

import java.util.List;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.input.PromptTemplate;
import dev.langchain4j.rag.AugmentationResult;
import dev.langchain4j.rag.DefaultRetrievalAugmentor;
import dev.langchain4j.rag.RetrievalAugmentor;
import dev.langchain4j.rag.content.injector.ContentInjector;
import dev.langchain4j.rag.content.injector.DefaultContentInjector;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.TurnId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.MeteredContentRetriever;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.quarkus.arc.Arc;

/**
 * Active memory: a retrieval step that runs before every reply and injects query-relevant memories
 * into the prompt, so recall no longer depends on the model choosing to call searchMemories.
 * Mirrors OpenClaw's "active memory" — most memory systems are reactive; this gives the agent one
 * bounded chance to surface relevant memory before the reply is generated.
 *
 * <p>
 * Wired as the {@code retrievalAugmentor} of the agent AI service and of the declarative {@code QlawkusAgent}. Config-gated via
 * {@code qlawkus.agent.active-memory.*}; when disabled it injects nothing. When the
 * lookup fails the facts are chosen without vectors ({@link OutageRetriever}), and a failure of that too costs the
 * recalled facts and never the reply ({@link BestEffortRetriever}).
 */
@ApplicationScoped
public class ActiveMemoryAugmentor implements Supplier<RetrievalAugmentor> {

    /**
     * Frames retrieved facts in the user message and surfaces each fact's {@code source} as
     * provenance, so the model knows these are recalled memories (not the user's words) and where
     * they came from. The instant each fact was saved goes along, so a corrected fact wins over the
     * one it corrects. Empty retrieval is a no-op, so this is safe to apply unconditionally.
     * The frame lives for one turn: the working memory stores cut it before persisting the turn
     * ({@link RecalledMemory}), so the window keeps only the owner's words.
     *
     * <p>
     * The injector's prompt template is not native-image safe to build at image build time, so
     * {@code ClientProcessor} marks this class for runtime class initialization
     * ({@code RuntimeInitializedClassBuildItem}); the field is then initialized at runtime.
     */
    private static final ContentInjector MEMORY_INJECTOR = DefaultContentInjector.builder()
            .promptTemplate(PromptTemplate.from(RecalledMemory.template()))
            .metadataKeysToInclude(List.of("source", FactStore.STORED_AT))
            .build();

    @Override
    public RetrievalAugmentor get() {
        AgentConfig.ActiveMemory activeMemory = Arc.container().instance(AgentConfig.class).get().activeMemory();
        boolean enabled = activeMemory.enabled();
        int maxResults = activeMemory.maxResults();
        double minScore = activeMemory.minScore();

        FactStore facts = Arc.container().instance(FactStore.class).get();
        ContentRetriever retriever;
        if (enabled) {
            EmbeddingStore<TextSegment> store = facts.embeddingStore();
            EmbeddingModel model = Arc.container().instance(EmbeddingModel.class).get();
            retriever = new OutageRetriever(EmbeddingStoreContentRetriever.builder()
                    .embeddingStore(store)
                    .embeddingModel(model)
                    .maxResults(maxResults)
                    .minScore(minScore)
                    .filter(metadataKey("source").isNotEqualTo(MemorySource.TRANSCRIPT.value()))
                    .build(), Arc.container().instance(OutageRecall.class).get());
        } else {
            retriever = query -> List.of();
        }
        RetrievalAugmentor recall = DefaultRetrievalAugmentor.builder()
                .contentRetriever(new BestEffortRetriever(new QuestionRetriever(new OutsideMemoryRetriever(new FactIdRetriever(
                        new MeteredContentRetriever(new WorkerScopedRetriever(new ExpiredFactFilter(retriever),
                                Arc.container().instance(WorkerMemoryPolicy.class).get()),
                                Arc.container().instance(AgentMeters.class).get()),
                        facts)))))
                .contentInjector(
                        (contents, message) -> RecalledFacts.keepOn(MEMORY_INJECTOR.inject(contents, message), contents))
                .build();
        return request -> named(recall.augment(request), request.metadata().chatMemoryId());
    }

    /** Every message that starts a turn passes here, with or without facts, so here it also gets the id of the turn. */
    private static AugmentationResult named(AugmentationResult result, Object conversation) {
        return AgentTurn.forConversation(conversation == null ? null : conversation.toString())
                .map(turn -> new AugmentationResult(TurnId.keepOn(result.chatMessage(), turn.id()), result.contents()))
                .orElse(result);
    }
}
