package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.time.temporal.ChronoUnit;
import java.util.List;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;
import org.jboss.resteasy.reactive.client.api.ClientMultipartForm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import dev.omatheusmesmo.qlawkus.http.HttpRetryClassifier;
import dev.omatheusmesmo.qlawkus.http.TransientHttpException;
import io.quarkus.rest.client.reactive.ClientExceptionMapper;
import io.quarkus.rest.client.reactive.ClientQueryParam;
import io.smallrye.faulttolerance.api.ExponentialBackoff;
import io.smallrye.mutiny.Uni;

/**
 * {@code @Retry} covers one API call, not one poll/send operation - a caller that calls a retried
 * method once still only ever gets up to 4 attempts. Only {@link TransientHttpException} (429, 5xx)
 * and {@code ProcessingException} (network-level failure) are retried; every other status - 401 will
 * never pass, for instance - propagates immediately.
 *
 * <p>
 * {@link #getUpdates} is long-polling: the {@code timeout} query param tells Telegram to hold the
 * connection open for up to that many seconds waiting for new messages, returning a normal 200 with
 * an empty {@code result} array if nothing arrives. That is a successful response, not a failure -
 * {@code @Retry} never sees it, since it only reacts to an actual non-2xx status or a network error.
 *
 * <p>
 * {@link #sendChatAction} is deliberately left without {@code @Retry}: it drives the best-effort
 * typing indicator, called synchronously on the message-receive path, and its caller already swallows
 * failures. Retrying it would only block that path for seconds without changing the outcome.
 */
@RegisterRestClient(configKey = "telegram-bot-api")
@Path("/bot{token}")
public interface TelegramBotClient {

    @POST
    @Path("/sendMessage")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
            TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
    @ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
    SendMessageResponse sendMessage(@PathParam("token") String token, SendMessageRequest request);

    @POST
    @Path("/createForumTopic")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
            TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
    @ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
    CreateForumTopicResponse createForumTopic(@PathParam("token") String token, CreateForumTopicRequest request);

    // A lost acknowledgement does not establish that the document was not delivered. Avoid duplicating it.
    @POST
    @Path("/sendDocument")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    Uni<SendMessageResponse> sendDocument(@PathParam("token") String token, ClientMultipartForm form);

    @POST
    @Path("/sendAudio")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    Uni<SendMessageResponse> sendAudio(@PathParam("token") String token, ClientMultipartForm form);

    @POST
    @Path("/editMessageText")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
            TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
    @ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
    void editMessageText(@PathParam("token") String token, EditMessageTextRequest request);

    @POST
    @Path("/deleteMessage")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
            TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
    @ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
    void deleteMessage(@PathParam("token") String token, DeleteMessageRequest request);

    @GET
    @Path("/getFile")
    @Produces(MediaType.APPLICATION_JSON)
    @Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
            TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
    @ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
    GetFileResponse getFile(@PathParam("token") String token, @QueryParam("file_id") String fileId);

    @GET
    @Path("/getUpdates")
    @Produces(MediaType.APPLICATION_JSON)
    @ClientQueryParam(name = "allowed_updates", value = "[\"message\",\"callback_query\",\"message_reaction\"]")
    @Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
            TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
    @ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
    GetUpdatesResponse getUpdates(@PathParam("token") String token,
            @QueryParam("offset") long offset,
            @QueryParam("timeout") int timeout);

    @POST
    @Path("/setWebhook")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
            TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
    @ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
    Uni<SetWebhookResponse> setWebhook(@PathParam("token") String token, SetWebhookRequest request);

    @GET
    @Path("/deleteWebhook")
    @Produces(MediaType.APPLICATION_JSON)
    @Retry(maxRetries = 3, delay = 500, delayUnit = ChronoUnit.MILLIS, jitter = 200, jitterDelayUnit = ChronoUnit.MILLIS, retryOn = {
            TransientHttpException.class, jakarta.ws.rs.ProcessingException.class })
    @ExponentialBackoff(maxDelay = 8000, maxDelayUnit = ChronoUnit.MILLIS)
    void deleteWebhook(@PathParam("token") String token);

    @POST
    @Path("/answerCallbackQuery")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    void answerCallbackQuery(@PathParam("token") String token, AnswerCallbackQueryRequest request);

    @POST
    @Path("/editMessageReplyMarkup")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    void editMessageReplyMarkup(@PathParam("token") String token, EditMessageReplyMarkupRequest request);

    @POST
    @Path("/sendChatAction")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    void sendChatAction(@PathParam("token") String token, SendChatActionRequest request);

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SetWebhookRequest(String url, @JsonProperty("secret_token") String secretToken,
            @JsonProperty("allowed_updates") List<String> allowedUpdates) {

        /** Telegram leaves reactions out unless they are asked for, and then sends only the kinds that are listed. */
        public SetWebhookRequest(String url, String secretToken) {
            this(url, secretToken, List.of("message", "callback_query", "message_reaction"));
        }

        @Override
        public String toString() {
            return "SetWebhookRequest";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SetWebhookResponse(boolean ok, boolean result) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SendMessageRequest(
            @JsonProperty("chat_id") String chatId,
            String text,
            @JsonProperty("parse_mode") String parseMode,
            @JsonProperty("reply_markup") InlineKeyboardMarkup replyMarkup,
            @JsonProperty("link_preview_options") LinkPreviewOptions linkPreviewOptions,
            @JsonProperty("message_thread_id") Long messageThreadId) {
        /**
         * Telegram fetches a preview of every URL in a message from its own servers, so a link
         * carrying private data would leak it on delivery. Previews are off unless a caller
         * passes explicit options.
         */
        public SendMessageRequest {
            linkPreviewOptions = linkPreviewOptions == null ? LinkPreviewOptions.NO_PREVIEW : linkPreviewOptions;
        }

        public SendMessageRequest(String chatId, String text, String parseMode) {
            this(chatId, text, parseMode, null, null, null);
        }

        public SendMessageRequest(String chatId, String text, String parseMode, InlineKeyboardMarkup replyMarkup) {
            this(chatId, text, parseMode, replyMarkup, null, null);
        }
    }

    record CreateForumTopicRequest(@JsonProperty("chat_id") String chatId, String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CreateForumTopicResponse(boolean ok, ForumTopic result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ForumTopic(@JsonProperty("message_thread_id") long messageThreadId, String name) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LinkPreviewOptions(@JsonProperty("is_disabled") boolean disabled) {
        static final LinkPreviewOptions NO_PREVIEW = new LinkPreviewOptions(true);
    }

    record InlineKeyboardMarkup(@JsonProperty("inline_keyboard") List<List<InlineKeyboardButton>> inlineKeyboard) {
    }

    record InlineKeyboardButton(String text, @JsonProperty("callback_data") String callbackData) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AnswerCallbackQueryRequest(@JsonProperty("callback_query_id") String callbackQueryId, String text) {
    }

    record EditMessageReplyMarkupRequest(
            @JsonProperty("chat_id") String chatId,
            @JsonProperty("message_id") long messageId,
            @JsonProperty("reply_markup") InlineKeyboardMarkup replyMarkup) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record EditMessageTextRequest(
            @JsonProperty("chat_id") String chatId,
            @JsonProperty("message_id") long messageId,
            String text,
            @JsonProperty("parse_mode") String parseMode,
            @JsonProperty("link_preview_options") LinkPreviewOptions linkPreviewOptions) {
        /** Previews are off unless a caller passes explicit options; see {@link SendMessageRequest}. */
        public EditMessageTextRequest {
            linkPreviewOptions = linkPreviewOptions == null ? LinkPreviewOptions.NO_PREVIEW : linkPreviewOptions;
        }

        public EditMessageTextRequest(String chatId, long messageId, String text) {
            this(chatId, messageId, text, null, null);
        }
    }

    record DeleteMessageRequest(
            @JsonProperty("chat_id") String chatId,
            @JsonProperty("message_id") long messageId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotNameResponse(boolean ok, BotName result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotName(String name) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SetMyNameRequest(String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotDescriptionResponse(boolean ok, BotDescription result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotDescription(String description) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SetMyDescriptionRequest(String description) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotShortDescriptionResponse(boolean ok, BotShortDescription result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotShortDescription(@JsonProperty("short_description") String shortDescription) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SetMyShortDescriptionRequest(@JsonProperty("short_description") String shortDescription) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotCommandsResponse(boolean ok, List<BotCommand> result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotCommand(String command, String description) {
    }

    record SetMyCommandsRequest(List<BotCommand> commands) {
    }

    record SetMessageReactionRequest(
            @JsonProperty("chat_id") String chatId,
            @JsonProperty("message_id") long messageId,
            List<ReactionType> reaction) {
    }

    record ReactionType(String type, String emoji) {

        public static ReactionType ofEmoji(String emoji) {
            return new ReactionType("emoji", emoji);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SendMessageResponse(boolean ok, SentMessage result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SentMessage(@JsonProperty("message_id") long messageId) {
    }

    record SendChatActionRequest(
            @JsonProperty("chat_id") String chatId,
            String action) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GetFileResponse(boolean ok, FileResult result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FileResult(@JsonProperty("file_path") String filePath) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GetUpdatesResponse(boolean ok, List<TelegramUpdate> result) {
    }

    @GET
    @Path("/getMyName")
    @Produces(MediaType.APPLICATION_JSON)
    BotNameResponse getMyName(@PathParam("token") String token);

    @POST
    @Path("/setMyName")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    void setMyName(@PathParam("token") String token, SetMyNameRequest request);

    @GET
    @Path("/getMyDescription")
    @Produces(MediaType.APPLICATION_JSON)
    BotDescriptionResponse getMyDescription(@PathParam("token") String token);

    @POST
    @Path("/setMyDescription")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    void setMyDescription(@PathParam("token") String token, SetMyDescriptionRequest request);

    @GET
    @Path("/getMyShortDescription")
    @Produces(MediaType.APPLICATION_JSON)
    BotShortDescriptionResponse getMyShortDescription(@PathParam("token") String token);

    @POST
    @Path("/setMyShortDescription")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    void setMyShortDescription(@PathParam("token") String token, SetMyShortDescriptionRequest request);

    @GET
    @Path("/getMyCommands")
    @Produces(MediaType.APPLICATION_JSON)
    BotCommandsResponse getMyCommands(@PathParam("token") String token);

    @POST
    @Path("/setMyCommands")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    void setMyCommands(@PathParam("token") String token, SetMyCommandsRequest request);

    @POST
    @Path("/setMessageReaction")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    void setMessageReaction(@PathParam("token") String token, SetMessageReactionRequest request);

    @ClientExceptionMapper
    static RuntimeException toException(Response response) {
        return HttpRetryClassifier.classify(response);
    }
}
