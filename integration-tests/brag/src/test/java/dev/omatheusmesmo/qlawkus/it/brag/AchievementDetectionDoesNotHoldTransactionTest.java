package dev.omatheusmesmo.qlawkus.it.brag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.inject.Inject;
import jakarta.transaction.Status;
import jakarta.transaction.TransactionManager;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.tools.brag.AchievementProcessor;
import dev.omatheusmesmo.qlawkus.tools.brag.BragEntry;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The transaction reaper cancels a transaction after 60 seconds, so a model call made while one is open
 * loses the entry when the model is slow (#842). The model is asked twice, once to detect the achievement
 * and once to translate its impact; neither may see a transaction.
 */
@QuarkusTest
@Execution(ExecutionMode.SAME_THREAD)
class AchievementDetectionDoesNotHoldTransactionTest {

    @InjectMock
    ChatModel chatModel;

    @Inject
    AchievementProcessor processor;

    @Inject
    TransactionManager transactions;

    @AfterEach
    @Transactional
    void cleanup() {
        BragEntry.deleteAll();
    }

    @Test
    void neitherModelCallRunsInsideATransaction() {
        List<Integer> statuses = new CopyOnWriteArrayList<>();
        when(chatModel.chat(anyString())).thenAnswer(invocation -> {
            statuses.add(transactions.getStatus());
            return statuses.size() == 1 ? "Deployed hotfix to production" : "Cut the error rate by 60%";
        });

        processor.extractAndStore(List.of(new UserMessage("I deployed the hotfix"), AiMessage.from("Good work.")));

        assertEquals(List.of(Status.STATUS_NO_TRANSACTION, Status.STATUS_NO_TRANSACTION), statuses);
        BragEntry stored = QuarkusTransaction.requiringNew()
                .call(() -> BragEntry.<BragEntry> find("achievement", "Deployed hotfix to production").firstResult());
        assertEquals("Cut the error rate by 60%", stored.impact);
    }

    @Test
    void anAchievementAlreadyRecordedCostsNoImpactCall() {
        when(chatModel.chat(anyString())).thenReturn("Cut the error rate by 60%");

        processor.persistAchievement("Fixed the auth bug");
        processor.persistAchievement("Fixed the auth bug");

        verify(chatModel, times(1)).chat(anyString());
        assertEquals(1L, QuarkusTransaction.requiringNew().call(() -> BragEntry.count("achievement", "Fixed the auth bug")));
    }
}
