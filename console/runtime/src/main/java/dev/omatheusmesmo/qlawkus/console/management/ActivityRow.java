package dev.omatheusmesmo.qlawkus.console.management;

import io.quarkus.qute.TemplateData;

/**
 * One row in the console Activity timeline.
 */
@TemplateData
public record ActivityRow(
        TimeLabel when,
        String kindLabel,
        String name,
        String crewHref,
        String outcome,
        String outcomeTone,
        String duration,
        String destination,
        boolean waitingOnYou,
        String waitingLabel,
        String approvalHref
) {
}
