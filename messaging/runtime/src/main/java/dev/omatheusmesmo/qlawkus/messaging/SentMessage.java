package dev.omatheusmesmo.qlawkus.messaging;

/** A message the platform accepted, named as the platform names it in what it reports about that message later. */
public record SentMessage(String chatId, String messageId) {
}
