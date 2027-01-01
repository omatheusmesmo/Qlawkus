package dev.omatheusmesmo.qlawkus.cognition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.quarkus.logging.Log;

/**
 * How many skills there may be before the agent stops learning new ones by itself. It never stops the owner, or a skill
 * the agent was asked for. The owner is told once each time the limit is reached, also across a restart: a file under the
 * state root says that the notice arrived.
 */
@ApplicationScoped
public class SkillLimit {

    static final String MARKER = "skill-limit-told";

    private final SkillStore skills;
    private final int maxTotal;
    private final Path toldFile;
    private final OwnerChatDirectory chats;
    private final Consumer<MessageCardReadyEvent> notices;
    private boolean told;

    @Inject
    public SkillLimit(SkillStore skills, SkillsConfig config, AgentConfig agent, OwnerChatDirectory chats,
            Event<MessageCardReadyEvent> notices) {
        this(skills, config.maxTotal(), Path.of(agent.state().root(), MARKER), chats, notices::fireAsync);
    }

    SkillLimit(SkillStore skills, int maxTotal, Path toldFile, OwnerChatDirectory chats,
            Consumer<MessageCardReadyEvent> notices) {
        this.skills = skills;
        this.maxTotal = maxTotal;
        this.toldFile = toldFile;
        this.chats = chats;
        this.notices = notices;
        this.told = Files.exists(toldFile);
    }

    /** Whether there are as many skills as allowed, whatever their state. The ones inside an extension do not count. */
    public boolean isReached() {
        return skills.inventory().stream().filter(skill -> skill.creator() != SkillCreator.BUNDLED).count() >= maxTotal;
    }

    /** Whether the agent may not learn now, telling the owner when that is new. */
    synchronized boolean stopsLearning() {
        boolean reached = isReached();
        if (reached && !told) {
            chats.mostRecent().ifPresent(chat -> {
                told = true;
                notices.accept(new MessageCardReadyEvent(MessageOrigin.SYSTEM_NOTICE, chat.providerId(), chat.chatId(),
                        notice(), this::remember));
            });
        } else if (!reached && told) {
            told = false;
            forget();
        }
        return reached;
    }

    private MessageCard notice() {
        return MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU, "I have as many skills as I may keep")
                .line(new OwnedText("There are " + maxTotal + " or more, so I stopped learning new ones by myself. "
                        + "I can still save one when you ask me to."))
                .line(new OwnedText("Delete the ones you do not need on the Skills page of the console, or raise "
                        + "qlawkus.skills.max-total."))
                .build();
    }

    /** Runs when the notice arrives, which can be after the number fell again. Then there is nothing to remember. */
    private synchronized void remember() {
        if (!told) {
            return;
        }
        try {
            Files.createDirectories(toldFile.getParent());
            Files.writeString(toldFile, "");
        } catch (IOException e) {
            Log.warnf("The owner may be told again that the skill limit is reached: %s", e.getMessage());
        }
    }

    private void forget() {
        try {
            Files.deleteIfExists(toldFile);
        } catch (IOException e) {
            Log.warnf("The owner may not be told the next time the skill limit is reached: %s", e.getMessage());
        }
    }
}
