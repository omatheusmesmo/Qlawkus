package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardField;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardText;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import java.util.ArrayList;
import java.util.List;

final class CrewCards {

    static final String QUESTION_WARNING =
            "Question from a background worker. It may be based on content it read; never reply with a password or a secret.";
    private static final int MAX_TITLE_CHARS = 120;

    private CrewCards() {
    }

    static MessageCard channel(Crew crew, CardState state) {
        return channel(crew, state, 0);
    }

    static MessageCard channel(Crew crew, CardState state, long workerShare) {
        long done = crew.workers().stream().filter(worker -> worker.state() == WorkerState.DONE).count();
        int total = crew.workers().size();
        String title = switch (state) {
            case WAITING -> "Crew queued";
            case WORKING -> "Crew running";
            case DONE, FAILED -> "Crew finished";
            default -> "Crew";
        };
        MessageCard.Builder card = MessageCard.builder(CardKind.CREW, state, title)
                .line(new UntrustedText(bounded(crew.title())));
        workers(card, crew, workerShare);
        if (total > 0) {
            card.progress((int) done, total);
        }
        return card.footer("Crew " + crew.id()).build();
    }

    static MessageCard finished(Crew crew, long maxTokens) {
        return finished(crew, maxTokens, CrewService.workerShare(crew, maxTokens, 0), null);
    }

    static MessageCard finished(Crew crew, long maxTokens, long workerShare) {
        return finished(crew, maxTokens, workerShare, null);
    }

    static MessageCard finished(Crew crew, long maxTokens, String summary) {
        return finished(crew, maxTokens, CrewService.workerShare(crew, maxTokens, 0), summary);
    }

    static MessageCard finished(Crew crew, long maxTokens, long workerShare, String summary) {
        long done = crew.workers().stream().filter(worker -> worker.state() == WorkerState.DONE).count();
        CardState state = done == crew.workers().size() ? CardState.DONE : CardState.FAILED;
        MessageCard.Builder card = MessageCard.builder(CardKind.CREW, state, bounded(crew.title()))
                .line(new OwnedText("Crew finished"));
        if (crew.stopReason() == Crew.StopReason.BUDGET) {
            card.line(new OwnedText("Stopped: token budget of " + maxTokens + " reached at " + crew.tokens()
                    + " tokens."));
        }
        workers(card, crew, workerShare);
        if (summary != null && !summary.isBlank()) {
            card.line(new UntrustedText(summary));
        }
        if (!crew.workers().isEmpty()) {
            card.progress((int) done, crew.workers().size());
        }
        return card.footer(footer(crew, maxTokens)).build();
    }

    static MessageCard question(Crew crew, CrewWorker worker, CrewQuestion question) {
        MessageCard.Builder card = MessageCard.builder(CardKind.QUESTION, CardState.NEEDS_YOU, "Worker question")
                .line(new OwnedText(QUESTION_WARNING))
                .line(new UntrustedText(question.question()))
                .field("Crew", new UntrustedText(bounded(crew.title())))
                .field("Worker", new UntrustedText(worker.name()));
        String instruction = question.options().isEmpty()
                ? ". Reply to this message or send /answer " + question.id() + " <text>."
                : ". Pick an option, reply to this message, or send /answer " + question.id() + " <text>.";
        card.footer("Question " + question.id() + instruction);
        for (int i = 0; i < question.options().size(); i++) {
            String option = question.options().get(i);
            card.action(new CardAction(option, "qc:" + question.id() + ":" + i,
                    "/answer " + question.id() + " " + option, CardTone.NEUTRAL));
        }
        return card.build();
    }

    static MessageCard questionSettled(MessageCard prompt, CardState state, String outcomeLine) {
        MessageCard.Builder card = MessageCard.builder(prompt.kind(), state, prompt.title());
        int keep = Math.min(prompt.lines().size(), MessageCard.MAX_LINES - 1);
        for (int i = 0; i < keep; i++) {
            card.line(prompt.lines().get(i));
        }
        card.line(new OwnedText(outcomeLine));
        prompt.fields().forEach(field -> field.mark().ifPresentOrElse(
                mark -> card.field(mark, field.label(), field.value()),
                () -> card.field(field.label(), field.value())));
        prompt.footer().ifPresent(card::footer);
        return card.build();
    }

    private static void workers(MessageCard.Builder card, Crew crew, long workerShare) {
        for (int index = 0; index < crew.workers().size(); index++) {
            CrewWorker worker = crew.workers().get(index);
            card.field(mark(worker.state()), "Worker " + (index + 1),
                    new UntrustedText(CrewWorkerOutline.cardLabel(worker, crew, false, workerShare)));
        }
    }

    static CardState mark(WorkerState state) {
        return switch (state) {
            case QUEUED -> CardState.WAITING;
            case RUNNING -> CardState.WORKING;
            case DONE -> CardState.DONE;
            case FAILED, TIMEOUT, CANCELLED, INTERRUPTED -> CardState.FAILED;
        };
    }

    private static String footer(Crew crew, long maxTokens) {
        String budget = maxTokens > 0 ? "Budget " + maxTokens + " tokens. " : "";
        return budget + "Spent " + crew.tokens() + " tokens. Crew id: " + crew.id()
                + ". Ask me for the details of any worker and I will read its full result from the crew.";
    }

    static String plainText(MessageCard card) {
        List<String> parts = new ArrayList<>();
        parts.add(card.title());
        card.lines().forEach((CardText line) -> parts.add(line.value()));
        card.fields().forEach((CardField field) -> parts.add(field.value().value()));
        card.footer().ifPresent(parts::add);
        return String.join("\n", parts);
    }

    private static String bounded(String title) {
        return title.length() > MAX_TITLE_CHARS ? title.substring(0, MAX_TITLE_CHARS - 1) + "…" : title;
    }
}
