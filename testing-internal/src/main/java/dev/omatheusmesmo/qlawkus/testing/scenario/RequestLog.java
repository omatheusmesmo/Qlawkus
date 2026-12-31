package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The chat requests the agent sent, as the JSON text the provider received, and the answers it gets back. */
public class RequestLog {

    /** What the scripted model answers with, once, to the first request that offers tools. */
    sealed interface Answer {

        record Call(String tool, String arguments) implements Answer {
        }

        record Say(String text) implements Answer {
        }
    }

    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final Queue<Answer> script = new ConcurrentLinkedQueue<>();

    void add(String body) {
        bodies.add(body);
    }

    public List<String> bodies() {
        return List.copyOf(bodies);
    }

    /** The names of the tools the model was told about, in the requests after the first {@code skip}. */
    Set<String> offered(int skip) {
        return bodies.stream().skip(skip).map(JsonMapper.shared()::readTree)
                .flatMap(request -> request.path("tools").valueStream())
                .map(tool -> tool.path("function").path("name").asString()).collect(Collectors.toUnmodifiableSet());
    }

    /** Every text of the messages the model got, in the requests after the first {@code skip}. */
    String told(int skip) {
        return bodies.stream().skip(skip).map(JsonMapper.shared()::readTree)
                .flatMap(request -> texts(request.path("messages"))).collect(Collectors.joining("\n"));
    }

    private static Stream<String> texts(JsonNode node) {
        return node.isContainer() ? node.valueStream().flatMap(RequestLog::texts)
                : Stream.of(node).filter(JsonNode::isString).map(JsonNode::asString);
    }

    /** Forgets the requests and keeps the script. */
    public void clear() {
        bodies.clear();
    }

    public void willCall(String tool, String arguments) {
        script.add(new Answer.Call(tool, arguments));
    }

    public void willSay(String text) {
        script.add(new Answer.Say(text));
    }

    Optional<Answer> next() {
        return Optional.ofNullable(script.poll());
    }

    public boolean scriptIsDone() {
        return script.isEmpty();
    }

    /** Drops the answers nobody asked for and says how many there were. */
    public int dropScript() {
        int left = 0;
        while (script.poll() != null) {
            left++;
        }
        return left;
    }
}
