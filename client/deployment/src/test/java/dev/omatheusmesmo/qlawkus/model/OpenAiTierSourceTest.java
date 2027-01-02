package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;

class OpenAiTierSourceTest {

    @Test
    void theOpenAiClientServesEveryTierByName() {
        ChatModel primary = new ChatModel() {
        };
        ChatModel secondary = new ChatModel() {
        };
        ChatModel fallback = new ChatModel() {
        };
        StreamingChatModel streamingPrimary = new StreamingChatModel() {
        };
        StreamingChatModel streamingSecondary = new StreamingChatModel() {
        };
        StreamingChatModel streamingFallback = new StreamingChatModel() {
        };
        OpenAiTierSource source = new OpenAiTierSource(holding(primary), holding(secondary), holding(fallback),
                holding(streamingPrimary), holding(streamingSecondary), holding(streamingFallback));

        assertEquals("openai", source.kind());
        assertSame(primary, source.chat("primary"));
        assertSame(secondary, source.chat("secondary"));
        assertSame(fallback, source.chat("fallback"));
        assertSame(streamingPrimary, source.streaming("primary"));
        assertSame(streamingSecondary, source.streaming("secondary"));
        assertSame(streamingFallback, source.streaming("fallback"));
        assertThrows(IllegalArgumentException.class, () -> source.chat("unknown"));
        assertThrows(IllegalArgumentException.class, () -> source.streaming("unknown"));
    }

    @Test
    void kindAnswersWithoutResolvingAnyModel() {
        OpenAiTierSource source = new OpenAiTierSource(throwing(), throwing(), throwing(),
                throwing(), throwing(), throwing());

        assertEquals("openai", source.kind());
    }

    private static <T> Instance<T> holding(T model) {
        return instance((proxy, method, args) -> {
            assertEquals("get", method.getName());
            return model;
        });
    }

    private static <T> Instance<T> throwing() {
        return instance((proxy, method, args) -> {
            throw new AssertionError("Should not resolve model: " + method.getName());
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> Instance<T> instance(InvocationHandler handler) {
        return (Instance<T>) Proxy.newProxyInstance(OpenAiTierSourceTest.class.getClassLoader(),
                new Class<?>[] { Instance.class }, handler);
    }
}
