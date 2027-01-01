package dev.omatheusmesmo.qlawkus.model;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;

/**
 * The bare chat models of one client, named by the kind prefix they answer. {@link
 * dev.omatheusmesmo.qlawkus.redaction.ModelTiers} picks the source of the active prefix at start and wraps what it
 * gives.
 */
public interface TierSource {

    String kind();

    ChatModel chat(String tier);

    StreamingChatModel streaming(String tier);
}
