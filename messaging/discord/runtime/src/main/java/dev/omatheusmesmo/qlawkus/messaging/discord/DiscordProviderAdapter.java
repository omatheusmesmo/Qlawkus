package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import dev.omatheusmesmo.qlawkus.attachment.AttachmentRejected;
import dev.omatheusmesmo.qlawkus.attachment.ChatAttachment;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.messaging.DeliveryFailure;
import dev.omatheusmesmo.qlawkus.messaging.DeliveryProblems;
import dev.omatheusmesmo.qlawkus.messaging.MediaDownloader;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.MessagingLog;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.MessagingProvider;
import dev.omatheusmesmo.qlawkus.messaging.MessagingResponse;
import dev.omatheusmesmo.qlawkus.messaging.SentMessage;
import dev.omatheusmesmo.qlawkus.messaging.TurnOutcome;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewQuestionCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSink;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import discord4j.common.ReactorResources;
import discord4j.common.util.Snowflake;
import discord4j.core.DiscordClientBuilder;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.event.domain.interaction.ButtonInteractionEvent;
import discord4j.core.event.domain.interaction.ChatInputAutoCompleteEvent;
import discord4j.core.event.domain.interaction.ChatInputInteractionEvent;
import discord4j.core.event.domain.message.MessageCreateEvent;
import discord4j.core.event.domain.message.ReactionAddEvent;
import discord4j.core.event.domain.message.ReactionRemoveEvent;
import discord4j.core.event.domain.message.ReactionUserEmojiEvent;
import discord4j.core.event.domain.thread.ThreadChannelDeleteEvent;
import discord4j.core.event.domain.thread.ThreadChannelUpdateEvent;
import discord4j.core.object.MessageReference;
import discord4j.core.object.command.ApplicationCommandInteractionOption;
import discord4j.core.object.command.ApplicationCommandInteractionOptionValue;
import discord4j.core.object.emoji.UnicodeEmoji;
import discord4j.core.object.entity.Attachment;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.User;
import discord4j.core.object.entity.channel.GuildChannel;
import discord4j.core.object.entity.channel.MessageChannel;
import discord4j.core.object.entity.channel.ThreadChannel;
import discord4j.core.spec.InteractionApplicationCommandCallbackSpec;
import discord4j.core.spec.InteractionCallbackSpec;
import discord4j.core.spec.InteractionReplyEditSpec;
import discord4j.core.spec.MessageCreateFields;
import discord4j.core.spec.MessageCreateSpec;
import discord4j.discordjson.json.ApplicationCommandOptionChoiceData;
import discord4j.discordjson.json.MessageCreateRequest;
import discord4j.discordjson.json.MessageData;
import discord4j.discordjson.json.MessageEditRequest;
import discord4j.gateway.intent.Intent;
import discord4j.gateway.intent.IntentSet;
import discord4j.rest.entity.RestMessage;
import discord4j.rest.http.client.ClientException;
import discord4j.rest.json.response.ErrorResponse;
import discord4j.rest.response.ResponseFunction;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import io.smallrye.mutiny.Uni;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.netty.resources.ConnectionProvider;
import reactor.util.retry.Retry;

@ApplicationScoped
public class DiscordProviderAdapter implements MessagingProvider {

    /**
     * Idle time after which the HTTP pool drops a connection. Discord's edge closes idle connections
     * on its own, and a task that fires once a day found the pool full of connections already reset
     * (observed as {@code Connection reset by peer} on the first write). Evicting well before that
     * means the next request opens a fresh connection instead of reusing a dead one.
     */
    static final Duration HTTP_MAX_IDLE_TIME = Duration.ofSeconds(20);

    /** How often the pool looks for connections past {@link #HTTP_MAX_IDLE_TIME}, in the background. */
    static final Duration HTTP_EVICT_INTERVAL = Duration.ofSeconds(10);

    /**
     * Retries a send whose connection failed. Several pooled connections can be stale at once, so a
     * single retry is not enough; only I/O failures are retried, so a refusal from Discord is never
     * repeated. Every send carries one enforced nonce, which makes a retry after a lost reply safe.
     */
    private static final int BAD_REQUEST = 400;

    private static final Retry SEND_RETRY = Retry.backoff(3, Duration.ofMillis(250))
            .filter(failure -> FailureChain.first(failure, IOException.class).isPresent())
            .onRetryExhaustedThrow((spec, signal) -> signal.failure());

    private static final Retry LOGIN_RETRY = Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1))
            .maxBackoff(Duration.ofMinutes(1))
            .doBeforeRetry(signal -> Log.warnf("Discord: Gateway login attempt %d failed, retrying: %s",
                    signal.totalRetries() + 1,
                    DeliveryProblems.explain("discord", signal.failure(), failureOf(signal.failure()))));

    private final DiscordConfig config;
    private final MediaDownloader mediaDownloader;
    private final MessagingOrchestrator orchestrator;
    private final DiscordSlashCommandRegistrar slashCommandRegistrar;
    private final MessagingAuthService authService;
    private final BrandTokens brand;
    private final DiscordPresence presence;
    private final DiscordSlashCommands slashCommands;
    private final DiscordAppEmojis appEmojis;
    private final DiscordCrewSessions crewSessions;
    private final DiscordSessionThreads sessionThreads;
    private volatile GatewayDiscordClient gatewayClient;
    private volatile boolean malformedToken;
    private final ConcurrentHashMap<String, Boolean> guildChannels = new ConcurrentHashMap<>();

    Duration reactionDelay = Duration.ofSeconds(10);
    private Disposable loginSubscription;
    private boolean stopping;

    DiscordProviderAdapter(DiscordConfig config, MediaDownloader mediaDownloader, MessagingOrchestrator orchestrator,
            DiscordSlashCommandRegistrar slashCommandRegistrar, MessagingAuthService authService, BrandTokens brand,
            DiscordPresence presence, DiscordSlashCommands slashCommands, DiscordAppEmojis appEmojis,
            DiscordCrewSessions crewSessions, DiscordSessionThreads sessionThreads) {
        this.config = config;
        this.mediaDownloader = mediaDownloader;
        this.orchestrator = orchestrator;
        this.slashCommandRegistrar = slashCommandRegistrar;
        this.authService = authService;
        this.brand = brand;
        this.presence = presence;
        this.slashCommands = slashCommands;
        this.appEmojis = appEmojis;
        this.crewSessions = crewSessions;
        this.sessionThreads = sessionThreads;
    }

    void onStart(@Observes StartupEvent event) {
        if (config.botToken().isEmpty() || config.botToken().get().isBlank()) {
            Log.info("Discord: bot-token not configured, skipping Gateway connection");
            return;
        }

        String token = config.botToken().get();
        if (!DiscordConfig.isValidTokenFormat(token)) {
            malformedToken = true;
            Log.error("Discord: bot-token is malformed and Gateway connection was skipped. "
                    + "Copy the Bot token from the Discord Developer Portal Bot section "
                    + "(not the client secret or public key) and restart.");
            return;
        }

        IntentSet intents = IntentSet.of(
                Intent.GUILDS,
                Intent.GUILD_MESSAGES,
                Intent.GUILD_MESSAGE_REACTIONS,
                Intent.MESSAGE_CONTENT,
                Intent.DIRECT_MESSAGES,
                Intent.DIRECT_MESSAGE_REACTIONS);

        try {
            var login = DiscordClientBuilder.create(token)
                    .setReactorResources(reactorResources())
                    // Discord4j's request queue already retries 429s automatically; 5xx needs this
                    // explicit opt-in.
                    .onClientResponse(ResponseFunction.retryOnceOnErrorStatus(500, 502, 503, 504))
                    .build()
                    .gateway()
                    .setEnabledIntents(intents)
                    .login();
            connect(login);
        } catch (IllegalArgumentException failure) {
            malformedToken = true;
            Log.errorf("Discord: bot-token was rejected by the Discord client (%s) and Gateway connection was skipped. "
                    + "Copy the Bot token from the Discord Developer Portal Bot section and restart.",
                    failure.getClass().getSimpleName());
        }
    }

    static ReactorResources reactorResources() {
        ConnectionProvider pool = ConnectionProvider.builder("discord4j")
                .maxIdleTime(HTTP_MAX_IDLE_TIME)
                .evictInBackground(HTTP_EVICT_INTERVAL)
                .build();
        return ReactorResources.builder().httpClient(ReactorResources.newHttpClient(pool)).build();
    }

    synchronized void connect(Mono<GatewayDiscordClient> login) {
        if (stopping) {
            return;
        }
        loginSubscription = login.retryWhen(LOGIN_RETRY)
                .subscribe(this::gatewayConnected, err -> Log.errorf(err, "Discord: Gateway connection handler failed"));
    }

    private synchronized void gatewayConnected(GatewayDiscordClient gateway) {
        if (stopping) {
            gateway.logout().subscribe(ignored -> {
            },
                    error -> Log.warnf(error, "Discord: late Gateway logout failed"));
            return;
        }
        gatewayClient = gateway;
        sessionThreads.setGateway(gateway);
        setupListeners(gateway);
        slashCommandRegistrar.register(gateway, config.applicationId().orElse(""), config.guildId());
        appEmojis.sync(gateway, config.applicationId().orElse(""));
        postStartupGreeting(gateway);
        presence.attach(gateway);
        Log.info("Discord: Gateway connected");
    }

    synchronized GatewayDiscordClient stop() {
        stopping = true;
        if (loginSubscription != null) {
            loginSubscription.dispose();
        }
        presence.detach();
        guildChannels.clear();
        GatewayDiscordClient gateway = gatewayClient;
        gatewayClient = null;
        sessionThreads.setGateway(null);
        return gateway;
    }

    GatewayDiscordClient gateway() {
        return gatewayClient;
    }

    /** Ready once the Gateway is connected, or when no bot token is set and nothing is going to connect it. */
    @Override
    public boolean isReady() {
        return !malformedToken
                && (gatewayClient != null || config.botToken().isEmpty() || config.botToken().get().isBlank());
    }

    private void postStartupGreeting(GatewayDiscordClient gateway) {
        config.startupChannelId().ifPresent(channelId -> gateway.getChannelById(Snowflake.of(channelId))
                .ofType(MessageChannel.class)
                .flatMap(channel -> channel.createMessage(config.startupGreeting()))
                .subscribe(
                        m -> Log.infof("Discord: startup greeting posted to channel=%s", channelId),
                        err -> Log.errorf(err, "Discord: failed to post startup greeting channel=%s: %s", channelId,
                                DeliveryProblems.explain("discord", err, failureOf(err)))));
    }

    private void setupListeners(GatewayDiscordClient gateway) {
        gateway.on(MessageCreateEvent.class)
                .filter(this::isUserMessage)
                .filter(this::isEnabledForChannel)
                .subscribe(this::handleMessage,
                        err -> Log.errorf(err, "Discord: message listener error"));

        gateway.on(ChatInputInteractionEvent.class)
                .subscribe(this::handleSlashCommand,
                        err -> Log.errorf(err, "Discord: slash command listener error"));

        gateway.on(ChatInputAutoCompleteEvent.class, this::handleAutoComplete)
                .subscribe(__ -> {
                }, err -> Log.errorf(err, "Discord: autocomplete listener error"));

        gateway.on(ButtonInteractionEvent.class, this::handleApprovalButton)
                .subscribe(__ -> {
                }, err -> Log.errorf(err, "Discord: button listener error"));

        gateway.on(ReactionAddEvent.class, event -> handleReaction(event, true))
                .subscribe(__ -> {
                }, err -> Log.errorf(err, "Discord: reaction listener error"));

        gateway.on(ReactionRemoveEvent.class, event -> handleReaction(event, false))
                .subscribe(__ -> {
                }, err -> Log.errorf(err, "Discord: reaction listener error"));

        gateway.on(ThreadChannelDeleteEvent.class, this::handleThreadChannelDelete)
                .subscribe(__ -> {
                }, err -> Log.errorf(err, "Discord: thread delete listener error"));

        gateway.on(ThreadChannelUpdateEvent.class, this::handleThreadChannelUpdate)
                .subscribe(__ -> {
                }, err -> Log.errorf(err, "Discord: thread update listener error"));
    }

    /** A thumb on a message the agent sent, given or taken away. In a thread the channel of the event is the thread. */
    Mono<Void> handleReaction(ReactionUserEmojiEvent event, boolean given) {
        Optional<Rating> rating = event.getEmoji().asUnicodeEmoji().map(UnicodeEmoji::getRaw).flatMap(ReplyReaction::ratingOf);
        if (rating.isEmpty()) {
            return Mono.empty();
        }
        var reaction = new ReplyReaction(providerId(), event.getChannelId().asString(), event.getUserId().asString(),
                event.getMessageId().asString(), given ? rating : Optional.empty(), given ? Optional.empty() : rating);
        return Mono.defer(() -> Mono.fromCompletionStage(orchestrator.react(reaction).subscribeAsCompletionStage()))
                .onErrorResume(failure -> {
                    Log.warnf("Discord: a reaction could not be saved: %s", failure.getMessage());
                    return Mono.empty();
                });
    }

    Mono<Void> handleThreadChannelDelete(ThreadChannelDeleteEvent event) {
        ThreadChannel thread = event.getChannel();
        String threadId = thread.getId().asString();
        thread.getParentId().ifPresent(parent -> sessionThreads.unbindDeletedThread(parent.asString(), threadId));
        return Mono.empty();
    }

    Mono<Void> handleThreadChannelUpdate(ThreadChannelUpdateEvent event) {
        boolean archived = event.getChannel().isArchived();
        event.getOld().filter(old -> old.isArchived() != archived)
                .ifPresent(old -> Log.debugf("Discord: task thread archive state thread=%s archived=%s",
                        event.getChannel().getId().asString(), archived));
        return Mono.empty();
    }

    /**
     * Handles a pressed Approve, Deny, Status or Cancel crew button. The press becomes the typed command or the
     * fixed crew turn from the user who pressed it and goes through the orchestrator, which applies the allowlist again; a
     * press by anyone
     * else is answered privately and leaves the buttons in place for the owner.
     */
    Mono<Void> handleApprovalButton(ButtonInteractionEvent event) {
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        DiscordApprovalButtons.Press approval = DiscordApprovalButtons.classify(event.getCustomId(), channelId, userId,
                authService);
        DiscordApprovalButtons.Press question = approval.outcome() == DiscordApprovalButtons.Outcome.IGNORE
                ? classifyQuestionButton(event.getCustomId(), channelId, userId)
                : approval;
        DiscordApprovalButtons.Press permission = question.outcome() == DiscordApprovalButtons.Outcome.IGNORE
                ? DiscordPermissionButtons.classify(event.getCustomId(), channelId, userId, authService)
                : question;
        DiscordApprovalButtons.Press session = permission.outcome() == DiscordApprovalButtons.Outcome.IGNORE
                ? DiscordSessionButtons.classify(event.getCustomId(), channelId, userId, authService)
                : permission;
        DiscordApprovalButtons.Press press = session.outcome() == DiscordApprovalButtons.Outcome.IGNORE
                ? DiscordCrewControls.classify(event.getCustomId(), channelId, userId, authService)
                : session;
        DiscordApprovalButtons.Press decision = press;
        return switch (decision.outcome()) {
            case IGNORE -> Mono.empty();
            case REJECT -> {
                Log.warnf("Discord: approval button press rejected userId=%s reason=allowlist", userId);
                yield event.reply("Not authorized.").withEphemeral(true);
            }
            case DECIDE -> event.deferEdit()
                    .then(Mono.defer(() -> Mono.fromCompletionStage(
                            orchestrator.process(decision.command()).subscribeAsCompletionStage())))
                    .onErrorResume(failure -> {
                        Log.errorf(failure, "Discord: approval button press failed userId=%s", userId);
                        return Mono.empty();
                    })
                    .then();
        };
    }

    private boolean isUserMessage(MessageCreateEvent event) {
        return event.getMessage().getAuthor()
                .map(author -> !author.isBot())
                .orElse(false);
    }

    /**
     * Direct messages and guild channels are gated independently: a guild has many voices and going
     * quiet there is a common ask, while the owner's DM is the private channel to the agent and
     * silencing it as a side effect of that would be surprising.
     */
    boolean isEnabledForChannel(MessageCreateEvent event) {
        return isDirectMessage(event) ? config.respondToDirectMessages() : config.respondToAllMessages();
    }

    private boolean isDirectMessage(MessageCreateEvent event) {
        return event.getGuildId().isEmpty();
    }

    private void handleMessage(MessageCreateEvent event) {
        Message msg = event.getMessage();
        MessagingMessage mapped = mapMessage(msg);
        if (mapped.text().isBlank() && mapped.audio().isEmpty() && mapped.attachments().isEmpty()) {
            if (hasAudioAttachment(msg)) {
                send(msg.getChannelId().asString(),
                        "⚠️ I could not process your audio (the download from Discord failed). Could you send it again?")
                        .subscribe().with(
                                ignored -> {
                                },
                                err -> Log.errorf(err, "Discord: failed to notify audio download error"));
            }
            return;
        }

        CompletionStage<TurnOutcome> processingStage = runTurn(msg, mapped);

        event.getMessage().getChannel()
                .ofType(MessageChannel.class)
                .flatMapMany(channel -> channel.typeUntil(Mono.fromCompletionStage(processingStage)))
                .subscribe(
                        __ -> {
                        },
                        err -> Log.errorf(err, "Discord: typing indicator failed userId=%s", mapped.userId()));
    }

    /**
     * Runs the owner's message as a turn with its reactions on the message. The stage completes when the turn ends,
     * with {@code null} when the reply could not be delivered, and never fails.
     */
    CompletionStage<TurnOutcome> runTurn(Message msg, MessagingMessage mapped) {
        presence.turnStarted();
        DiscordTurnReactions reactions = DiscordTurnReactions.start(msg, appEmojis, reactionDelay);
        return orchestrator.answer(mapped)
                .onTermination().invoke((outcome, failure, cancelled) -> reactions.finish(outcome))
                .onFailure().invoke(err -> Log.errorf(err,
                        "Discord: orchestrator failed userId=%s", mapped.userId()))
                .onFailure().recoverWithNull()
                .onTermination().invoke(presence::turnFinished)
                .subscribeAsCompletionStage();
    }

    private void handleSlashCommand(ChatInputInteractionEvent event) {
        switch (event.getCommandName()) {
            case "qlawkus" -> handleQlawkusCommand(event);
            case "approve", "deny" -> handleDecisionCommand(event, event.getCommandName())
                    .subscribe(__ -> {
                    }, err -> Log.errorf(err, "Discord: %s command failed", event.getCommandName()));
            case "crew" -> handleCrewCommand(event)
                    .subscribe(__ -> {
                    }, err -> Log.errorf(err, "Discord: crew command failed"));
            case "note" -> handleNoteCommand(event)
                    .subscribe(__ -> {
                    }, err -> Log.errorf(err, "Discord: note command failed"));
            case "retry" -> handleRetryCommand(event)
                    .subscribe(__ -> {
                    }, err -> Log.errorf(err, "Discord: retry command failed"));
            case "reset" -> handleResetCommand(event)
                    .subscribe(__ -> {
                    }, err -> Log.errorf(err, "Discord: reset command failed"));
            case "pause" -> handlePauseCommand(event)
                    .subscribe(__ -> {
                    }, err -> Log.errorf(err, "Discord: pause command failed"));
            default -> {
            }
        }
    }

    /**
     * Handles {@code /approve id:} and {@code /deny id:}. The command becomes the plain {@code /approve <id>}
     * or {@code /deny <id>} message from the user who typed it and goes through the orchestrator, exactly like a
     * button press, so the allowlist and the compare-and-set stay the only gate. The confirmation is private.
     */
    Mono<Void> handleDecisionCommand(ChatInputInteractionEvent event, String verb) {
        String id = textOption(event, "id");
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        DiscordApprovalButtons.Press press = slashCommands.decision(verb, id, channelId, userId);
        return switch (press.outcome()) {
            case IGNORE -> replyPrivately(event, "Usage: /" + verb + " id:<request id>");
            case REJECT -> {
                Log.warnf("Discord: /%s rejected userId=%s reason=allowlist", verb, userId);
                yield replyPrivately(event, "Not authorized.");
            }
            case DECIDE -> runPrivately(event, press.command(), "Sent /" + verb + " " + id + ".");
        };
    }

    /** Handles {@code /crew status}: an ordinary owner turn that asks the agent for the status of its crews. */
    Mono<Void> handleCrewCommand(ChatInputInteractionEvent event) {
        String sub = event.getOptions().stream().findFirst()
                .map(ApplicationCommandInteractionOption::getName).orElse("");
        if (!"status".equals(sub)) {
            return replyPrivately(event, "Usage: /crew status");
        }
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        DiscordApprovalButtons.Press press = slashCommands.crewStatus(channelId, userId);
        if (press.outcome() != DiscordApprovalButtons.Outcome.DECIDE) {
            return replyPrivately(event, "Not authorized.");
        }
        return runPrivately(event, press.command(), "Asked the agent for the status of its crews.");
    }

    /**
     * Handles {@code /note}: becomes the plain {@code /note <crew> [worker] <text>} message from the user who typed
     * it, so the coordinator can forward the note when {@code noteToCrew} is available (#700).
     */
    Mono<Void> handleNoteCommand(ChatInputInteractionEvent event) {
        String crew = textOption(event, "crew");
        String worker = textOption(event, "worker");
        String text = textOption(event, "text");
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        DiscordApprovalButtons.Press press = slashCommands.note(crew, worker, text, channelId, userId);
        return switch (press.outcome()) {
            case IGNORE -> replyPrivately(event, "Usage: /note crew:<id> worker:<name> text:<note>");
            case REJECT -> {
                Log.warnf("Discord: /note rejected userId=%s reason=allowlist", userId);
                yield replyPrivately(event, "Not authorized.");
            }
            case DECIDE -> runPrivately(event, press.command(), "Sent your note.");
        };
    }

    /** Handles {@code /retry}: becomes the plain message from the user who typed it, answered without the model. */
    Mono<Void> handleRetryCommand(ChatInputInteractionEvent event) {
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        DiscordApprovalButtons.Press press = slashCommands.retry(textOption(event, "crew"), textOption(event, "worker"),
                textOption(event, "note"), channelId, userId);
        return switch (press.outcome()) {
            case IGNORE -> replyPrivately(event, "Usage: /retry, or /retry crew:<id> worker:<name> note:<text>");
            case REJECT -> {
                Log.warnf("Discord: /retry rejected userId=%s reason=allowlist", userId);
                yield replyPrivately(event, "Not authorized.");
            }
            case DECIDE -> runPrivately(event, press.command(), "Asked to retry the worker.");
        };
    }

    private DiscordApprovalButtons.Press classifyQuestionButton(String customId, String channelId, String userId) {
        Optional<MessagingMessage> command = CrewQuestionCallbacks.toCommand("discord", channelId, userId, customId);
        if (command.isEmpty()) {
            return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.IGNORE, null);
        }
        if (!authService.mayCommand(command.get())) {
            return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.REJECT, null);
        }
        return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.DECIDE, command.get());
    }

    /**
     * Handles {@code /reset}: becomes the plain {@code /reset} message from the user who typed it, which the
     * orchestrator answers by clearing the conversation without the model (#797).
     */
    Mono<Void> handleResetCommand(ChatInputInteractionEvent event) {
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        DiscordApprovalButtons.Press press = slashCommands.reset(channelId, userId);
        if (press.outcome() != DiscordApprovalButtons.Outcome.DECIDE) {
            Log.warnf("Discord: /reset rejected userId=%s reason=allowlist", userId);
            return replyPrivately(event, "Not authorized.");
        }
        return runPrivately(event, press.command(), "Sent /reset.");
    }

    /**
     * Handles {@code /pause}: becomes the plain message from the user who typed it, which is answered without the
     * model by pausing or resuming autonomous work.
     */
    Mono<Void> handlePauseCommand(ChatInputInteractionEvent event) {
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        DiscordApprovalButtons.Press press = slashCommands.pause(textOption(event, "action"), channelId, userId);
        if (press.outcome() != DiscordApprovalButtons.Outcome.DECIDE) {
            Log.warnf("Discord: /pause rejected userId=%s reason=allowlist", userId);
            return replyPrivately(event, "Not authorized.");
        }
        return runPrivately(event, press.command(), "Sent " + press.command().text() + ".");
    }

    boolean isGuildChannel(String channelId) {
        Boolean cached = guildChannels.get(channelId);
        if (cached != null) {
            return cached;
        }
        GatewayDiscordClient gateway = gatewayClient;
        if (gateway == null) {
            return false;
        }
        boolean guild = gateway.getChannelById(Snowflake.of(channelId))
                .filter(GuildChannel.class::isInstance)
                .hasElement()
                .blockOptional(Duration.ofSeconds(2))
                .orElse(false);
        guildChannels.put(channelId, guild);
        return guild;
    }

    /**
     * Answers autocomplete of the {@code id} option with the pending request ids of this conversation. Anyone
     * outside the allowlist, and any other command or option, gets an empty list.
     */
    Mono<Void> handleAutoComplete(ChatInputAutoCompleteEvent event) {
        String command = event.getCommandName();
        List<ApplicationCommandOptionChoiceData> choices = List.of();
        if (("approve".equals(command) || "deny".equals(command)) && "id".equals(event.getFocusedOption().getName())) {
            String typed = event.getFocusedOption().getValue()
                    .map(ApplicationCommandInteractionOptionValue::asString).orElse("");
            choices = slashCommands.suggestions(typed,
                    event.getInteraction().getChannelId().asString(),
                    event.getInteraction().getUser().getId().asString());
        }
        return event.respondWithSuggestions(choices)
                .onErrorResume(failure -> {
                    Log.warnf("Discord: autocomplete response failed error=%s", failure.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    private Mono<Void> replyPrivately(ChatInputInteractionEvent event, String text) {
        return event.reply(InteractionApplicationCommandCallbackSpec.builder().content(text).ephemeral(true).build());
    }

    private Mono<Void> runPrivately(ChatInputInteractionEvent event, MessagingMessage command, String confirmation) {
        return event.deferReply(InteractionCallbackSpec.builder().ephemeral(true).build())
                .then(Mono.defer(() -> Mono.fromCompletionStage(
                        orchestrator.process(command).subscribeAsCompletionStage())))
                .then(Mono.defer(() -> event.editReply(InteractionReplyEditSpec.builder().contentOrNull(confirmation).build())))
                .then();
    }

    private void handleQlawkusCommand(ChatInputInteractionEvent event) {
        String sub = event.getOptions().stream()
                .findFirst()
                .map(ApplicationCommandInteractionOption::getName)
                .orElse("help");

        switch (sub) {
            case "ask" -> handleAskCommand(event);
            case "verbose" -> handleVerboseCommand(event);
            case "status" -> event.reply("✅ Qlawkus online").subscribe();
            case "help" -> event.reply(helpText()).subscribe();
            case "new", "sessions", "context", "resume", "close" -> runSessionSubcommand(event, sub)
                    .subscribe(__ -> {
                    }, err -> Log.errorf(err, "Discord: qlawkus %s failed", sub));
            default -> event.reply("Unknown subcommand. Use `/qlawkus help`.").subscribe();
        }
    }

    private Mono<Void> runSessionSubcommand(ChatInputInteractionEvent event, String sub) {
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        MessagingMessage command = new MessagingMessage("discord", channelId, userId, sessionCommandText(event, sub),
                Optional.empty());
        GatewayDiscordClient gateway = gatewayClient;
        if (gateway != null) {
            command = sessionThreads.mapThreadMessage(gateway, command, channelId);
        }
        return runPrivately(event, command, "Sent /" + sub + ".");
    }

    private static String textOption(ChatInputInteractionEvent event, String name) {
        return event.getOption(name)
                .flatMap(ApplicationCommandInteractionOption::getValue)
                .map(ApplicationCommandInteractionOptionValue::asString)
                .orElse("")
                .strip();
    }

    private static String sessionCommandText(ChatInputInteractionEvent event, String sub) {
        return switch (sub) {
            case "new" -> {
                boolean temp = event.getOption("new")
                        .flatMap(option -> option.getOption("temp"))
                        .flatMap(ApplicationCommandInteractionOption::getValue)
                        .map(ApplicationCommandInteractionOptionValue::asBoolean)
                        .orElse(false);
                String title = event.getOption("new")
                        .flatMap(option -> option.getOption("title"))
                        .flatMap(ApplicationCommandInteractionOption::getValue)
                        .map(ApplicationCommandInteractionOptionValue::asString)
                        .orElse("")
                        .strip();
                String prefix = temp ? "/new temp" : "/new";
                yield title.isBlank() ? prefix : prefix + " " + title;
            }
            case "sessions" -> "/sessions";
            case "context" -> "/context";
            case "resume" -> {
                String target = event.getOption("resume")
                        .flatMap(option -> option.getOption("target"))
                        .flatMap(ApplicationCommandInteractionOption::getValue)
                        .map(ApplicationCommandInteractionOptionValue::asString)
                        .orElse("")
                        .strip();
                yield "/resume " + target;
            }
            case "close" -> {
                boolean confirm = event.getOption("close")
                        .flatMap(option -> option.getOption("confirm"))
                        .flatMap(ApplicationCommandInteractionOption::getValue)
                        .map(ApplicationCommandInteractionOptionValue::asBoolean)
                        .orElse(false);
                String target = event.getOption("close")
                        .flatMap(option -> option.getOption("target"))
                        .flatMap(ApplicationCommandInteractionOption::getValue)
                        .map(ApplicationCommandInteractionOptionValue::asString)
                        .orElse("")
                        .strip();
                StringBuilder text = new StringBuilder("/close");
                if (!target.isBlank()) {
                    text.append(' ').append(target);
                }
                if (confirm) {
                    text.append(" confirm");
                }
                yield text.toString();
            }
            default -> "/" + sub;
        };
    }

    private void handleAskCommand(ChatInputInteractionEvent event) {
        String question = event.getOption("ask")
                .flatMap(opt -> opt.getOption("question"))
                .flatMap(ApplicationCommandInteractionOption::getValue)
                .map(ApplicationCommandInteractionOptionValue::asString)
                .orElse("");

        if (question.isBlank()) {
            event.reply("Pergunta vazia. Use `/qlawkus ask question:<sua pergunta>`.").subscribe();
            return;
        }

        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();

        event.deferReply().subscribe();

        MessagingMessage mapped = new MessagingMessage("discord", channelId, userId, question, Optional.empty());
        presence.turnStarted();
        orchestrator.process(mapped)
                .onTermination().invoke(presence::turnFinished)
                .subscribe().with(
                        r -> {
                        },
                        err -> Log.errorf(err, "Discord: ask command failed userId=%s", userId));
    }

    private void handleVerboseCommand(ChatInputInteractionEvent event) {
        String userId = event.getInteraction().getUser().getId().asString();
        String channelId = event.getInteraction().getChannelId().asString();
        MessagingMessage mapped = new MessagingMessage("discord", channelId, userId, "/verbose", Optional.empty());
        event.deferReply()
                .then(Mono.fromCallable(() -> orchestrator.cycleToolProgress(mapped))
                        .subscribeOn(Schedulers.boundedElastic()))
                .flatMap(event::editReply)
                .subscribe(__ -> {
                }, error -> Log.warnf("Discord verbose command failed: error=%s",
                        error.getClass().getSimpleName()));
    }

    private String helpText() {
        return """
                **Qlawkus** - autonomous engineering agent

                Commands:
                - `/qlawkus ask question:<text>` - ask the agent a question
                - `/qlawkus verbose` - cycle how much tool activity this chat sees
                - `/qlawkus status` - show agent status
                - `/qlawkus help` - show this help
                - `/qlawkus new` - start a task session here
                - `/qlawkus sessions` - list sessions
                - `/qlawkus resume` - resume a session here
                - `/qlawkus close` - close a session
                - `/qlawkus context` - show context use for this session
                - `/reset` - clear this conversation's context and start fresh
                - `/pause` - stop everything the agent starts by itself, `/pause off` to go on

                You can also just send a message in the channel (when `qlawkus.messaging.discord.respond-to-all-messages` is enabled) or in a DM.
                """;
    }

    public MessagingMessage mapMessage(Message msg) {
        String userId = msg.getAuthor().map(User::getId).map(Snowflake::asString).orElse("unknown");
        String channelId = msg.getChannelId().asString();
        Optional<String> crew = crewSessions.crewForThread(channelId);
        String chatId = crewSessions.parentChannelForThread(channelId).orElse(channelId);
        String text = msg.getContent();
        Optional<byte[]> audio = extractAudioAttachment(msg);
        var attachments = msg.getAttachments().stream()
                .filter(attachment -> !isAudio(attachment))
                .limit(ChatAttachment.MAX_COUNT + 1)
                .map(attachment -> new ChatAttachment(attachment.getContentType().orElse(null),
                        (long) attachment.getSize(), () -> downloadChatAttachment(attachment.getUrl())))
                .toList();
        String replyToMessageId = msg.getMessageReference()
                .flatMap(MessageReference::getMessageId)
                .map(Snowflake::asString)
                .orElse(null);
        MessagingMessage mapped = new MessagingMessage("discord", chatId, userId, text, audio, attachments)
                .withReplyTo(replyToMessageId);
        if (crew.isPresent()) {
            return mapped.inCrewThread(channelId, crew.get(), crewThreadContext(crew.get()));
        }
        GatewayDiscordClient gateway = gatewayClient;
        if (gateway == null) {
            return mapped;
        }
        return sessionThreads.mapThreadMessage(gateway, mapped, channelId);
    }

    static String crewThreadContext(String crewId) {
        return "This message was written in the Discord thread of crew " + crewId + ", so it is most likely about"
                + " that crew. Check it with crewStatus before answering about its workers or results.";
    }

    private byte[] downloadChatAttachment(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException failure) {
            throw new AttachmentRejected("Invalid Discord attachment URL.");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)
                || uri.getHost() == null
                || !DiscordMediaEndpoints.HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))
                || !uri.getPath().startsWith("/attachments/")) {
            throw new AttachmentRejected("Discord attachment URL is outside its media hosts.");
        }
        return mediaDownloader.downloadAttachment(uri);
    }

    private Optional<byte[]> extractAudioAttachment(Message msg) {
        return msg.getAttachments().stream()
                .filter(this::isAudio)
                .findFirst()
                .flatMap(this::downloadAttachment);
    }

    private boolean hasAudioAttachment(Message msg) {
        return msg.getAttachments().stream().anyMatch(this::isAudio);
    }

    private boolean isAudio(Attachment att) {
        return att.getContentType().map(ct -> ct.startsWith("audio/")).orElse(false);
    }

    private Optional<byte[]> downloadAttachment(Attachment att) {
        try {
            byte[] data = mediaDownloader.download(att.getUrl());
            Log.infof("Discord: downloaded audio attachment (%d bytes, %s)",
                    data.length, att.getContentType().orElse("unknown"));
            return Optional.of(data);
        } catch (Exception e) {
            Log.errorf("Discord: failed to download audio attachment after retries exception=%s",
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    @Override
    public String providerId() {
        return "discord";
    }

    @Override
    public Optional<NativeThreadSessionSupport> nativeThreadSessions() {
        return Optional.of(sessionThreads);
    }

    @Override
    public ChannelCapabilities capabilities() {
        return ChannelCapabilities.of(2000, Feature.NATIVE_THREADS, Feature.BUTTONS, Feature.PERMISSION_BUTTONS,
                Feature.COMMAND_MENU, Feature.MESSAGE_EDITING);
    }

    @Override
    public MessagingFormat supportedFormat() {
        return MessagingFormat.DISCORD_MARKDOWN;
    }

    @Override
    public Uni<MessagingResponse> receive(MessagingMessage message) {
        return orchestrator.process(message)
                .replaceWith(new MessagingResponse(message.chatId(), ""));
    }

    @Override
    public Uni<Void> send(String channelId, Optional<String> threadId, String text) {
        return send(threadId.orElse(channelId), text);
    }

    @Override
    public Uni<Void> send(String channelId, String text) {
        return sendText(channelId, Optional.empty(), text).replaceWithVoid();
    }

    @Override
    public Uni<Optional<SentMessage>> sendText(String channelId, Optional<String> threadId, String text) {
        String target = threadId.orElse(channelId);
        return postRequest(target, DiscordCardMessages.proseRequest(text, newNonce()))
                .map(message -> Optional.of(new SentMessage(target, message.id().asString())));
    }

    boolean isConnected() {
        return gatewayClient != null;
    }

    Optional<GatewayDiscordClient> connectedGateway() {
        return Optional.ofNullable(gatewayClient);
    }

    /**
     * Sends a system card as a Components V2 container. Discord refuses a payload with 400 when it cannot take
     * that shape, so the card is then sent as an embed of the same colour, and an embed it refuses too is sent as
     * text. Any other failure goes straight to text, which is the card's last form and never blocked by a shape.
     */
    @Override
    public Uni<Optional<String>> sendCard(String channelId, MessageCard card) {
        return postRequest(channelId, DiscordCardMessages.componentsRequest(card, brand, appEmojis::decorate, newNonce()))
                .onFailure(DiscordProviderAdapter::isRefusal)
                .recoverWithUni(refused -> postRequest(channelId,
                        DiscordCardMessages.embedRequest(card, brand, appEmojis::decorate, newNonce())))
                .map(DiscordProviderAdapter::messageRef)
                .onFailure().recoverWithUni(failure -> {
                    MessagingLog.warn(providerId(), channelId,
                            "Discord card could not be sent as a card, sending text error=%s",
                            MessagingLog.exceptionName(failure));
                    return sendCardText(channelId, card);
                });
    }

    /**
     * Edits the message that showed the card earlier, in the same three forms as {@link #sendCard}. If the
     * message can no longer be edited (it was deleted, or Discord refuses the edit), the card is sent again as a
     * new message, so the owner never loses the state.
     */
    @Override
    public Uni<Optional<String>> updateCard(String chatId, String messageRef, MessageCard card) {
        return Uni.createFrom()
                .deferred(() -> editMessage(chatId, messageRef,
                        DiscordCardMessages.componentsEdit(card, brand, appEmojis::decorate)))
                .onFailure(DiscordProviderAdapter::isRefusal)
                .recoverWithUni(refused -> editMessage(chatId, messageRef,
                        DiscordCardMessages.embedEdit(card, brand, appEmojis::decorate)))
                .map(DiscordProviderAdapter::messageRef)
                .onFailure().recoverWithUni(failure -> {
                    MessagingLog.warn(providerId(), chatId,
                            "Discord card could not be edited, sending it again error=%s",
                            MessagingLog.exceptionName(failure));
                    return sendCard(chatId, card);
                });
    }

    private Uni<Optional<String>> sendCardText(String channelId, MessageCard card) {
        return postRequest(channelId, DiscordCardMessages.textRequest(
                appEmojis.decorate(CardTextRenderer.render(card, supportedFormat())), newNonce()))
                .map(DiscordProviderAdapter::messageRef);
    }

    private Uni<MessageData> postRequest(String channelId, MessageCreateRequest request) {
        GatewayDiscordClient gateway = gatewayClient;
        if (gateway == null) {
            return Uni.createFrom().failure(new IllegalStateException("Discord Gateway not connected"));
        }
        var channel = gateway.getRestClient().getChannelById(Snowflake.of(channelId));
        return Uni.createFrom().completionStage(() -> Mono.defer(() -> channel.createMessage(request))
                .retryWhen(SEND_RETRY)
                .switchIfEmpty(Mono.error(new IllegalStateException("Discord createMessage returned no message")))
                .toFuture());
    }

    private Uni<MessageData> editMessage(String channelId, String messageId, MessageEditRequest request) {
        GatewayDiscordClient gateway = gatewayClient;
        if (gateway == null) {
            return Uni.createFrom().failure(new IllegalStateException("Discord Gateway not connected"));
        }
        RestMessage message = gateway.getRestClient().getChannelById(Snowflake.of(channelId))
                .getRestMessage(Snowflake.of(messageId));
        return Uni.createFrom().completionStage(() -> Mono.defer(() -> message.edit(request))
                .retryWhen(SEND_RETRY)
                .switchIfEmpty(Mono.error(new IllegalStateException("Discord edit returned no message")))
                .toFuture());
    }

    private static Optional<String> messageRef(MessageData message) {
        return Optional.of(message.id().asString());
    }

    /** Discord answers 400 when a payload's shape or API version is refused; other statuses say nothing about shape. */
    static boolean isRefusal(Throwable failure) {
        return FailureChain.first(failure, ClientException.class)
                .map(rejected -> rejected.getStatus().code() == BAD_REQUEST)
                .orElse(false);
    }

    @Override
    public Optional<ToolProgressSink> progressSink() {
        return Optional.ofNullable(gatewayClient).map(DiscordProgressEdits::new);
    }

    @Override
    public Optional<DeliveryFailure> deliveryFailure(Throwable failure) {
        return failureOf(failure);
    }

    static Optional<DeliveryFailure> failureOf(Throwable failure) {
        return FailureChain.first(failure, ClientException.class).map(DiscordProviderAdapter::discordFailure);
    }

    private static DeliveryFailure discordFailure(ClientException rejected) {
        Map<String, Object> body = rejected.getErrorResponse().map(ErrorResponse::getFields).orElse(Map.of());
        return new DeliveryFailure(rejected.getStatus().code(), text(body.get("code")));
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** A nonce within the 25 characters Discord accepts; a longer one makes it refuse the message. */
    static String newNonce() {
        return UUID.randomUUID().toString().substring(0, 25);
    }

    /**
     * Creates a message with one enforced nonce across every attempt. The spec is built per attempt
     * because a file body is a stream that a failed attempt may already have consumed.
     */
    private static Mono<Message> createMessage(GatewayDiscordClient gateway, String channelId,
            Supplier<MessageCreateSpec> spec) {
        String nonce = newNonce();
        return Mono.defer(() -> gateway.getChannelById(Snowflake.of(channelId))
                .ofType(MessageChannel.class)
                .flatMap(channel -> channel.createMessage(spec.get().withNonce(nonce).withEnforceNonce(true))))
                .retryWhen(SEND_RETRY);
    }

    @Override
    public Uni<Void> sendFile(String channelId, Optional<String> threadId, String filename, String mediaType, byte[] bytes) {
        return sendFile(threadId.orElse(channelId), filename, mediaType, bytes);
    }

    @Override
    public Uni<Void> sendFile(String channelId, String filename, String mediaType, byte[] bytes) {
        GatewayDiscordClient gateway = gatewayClient;
        if (gateway == null) {
            return Uni.createFrom().failure(new IllegalStateException("Discord Gateway not connected"));
        }
        return Uni.createFrom().completionStage(() -> createMessage(gateway, channelId,
                () -> voiceMessage(bytes, filename))
                .switchIfEmpty(Mono.error(new IllegalStateException("Discord did not acknowledge the file")))
                .toFuture()).replaceWithVoid();
    }

    @Override
    public Uni<Void> sendVoice(String channelId, byte[] audio, String filename, String fallbackText) {
        GatewayDiscordClient gateway = gatewayClient;
        if (gateway == null) {
            return Uni.createFrom().failure(new IllegalStateException("Discord Gateway not connected"));
        }

        return Uni.createFrom().completionStage(() -> createMessage(gateway, channelId,
                () -> voiceMessage(audio, filename)).toFuture())
                .replaceWithVoid();
    }

    /**
     * Builds the voice-note message. {@code MessageCreateFields.File.of} is used instead of the
     * {@code addFile} shorthand because it keeps the same two-argument shape across discord4j 3.2 and
     * 3.3: 3.3 replaced {@code addFile(String, InputStream)} with an overload that takes an
     * attachment description between the name and the stream.
     */
    static MessageCreateSpec voiceMessage(byte[] audio, String filename) {
        return MessageCreateSpec.builder()
                .addFile(MessageCreateFields.File.of(filename, new ByteArrayInputStream(audio)))
                .build();
    }
}
