package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.StringJoiner;

import dev.langchain4j.data.embedding.Embedding;

/** A vector as the text pgvector reads, for the statements that write one without the embedding store. */
final class VectorLiteral {

    private VectorLiteral() {
    }

    static String of(Embedding embedding) {
        StringJoiner literal = new StringJoiner(",", "[", "]");
        for (float component : embedding.vector()) {
            literal.add(Float.toString(component));
        }
        return literal.toString();
    }
}
