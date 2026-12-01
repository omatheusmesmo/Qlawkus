package dev.omatheusmesmo.qlawkus.card;

/** Text inside a card: either written by the code or produced by the model or a tool. */
public sealed interface CardText permits OwnedText, UntrustedText {

    String value();
}
