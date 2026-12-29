package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;

import dev.omatheusmesmo.qlawkus.ops.security.SecurityAcknowledgement;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityFinding;
import io.quarkus.qute.TemplateData;

/**
 * A risky setting as the overview shows it.
 *
 * @param earlier the state the owner accepted before, when it is not the state of now, or null
 */
@TemplateData
public record SecurityRow(String id, boolean high, String state, String risk, String action, String reason, String by,
        TimeLabel at, String earlier) {

    static SecurityRow of(SecurityFinding finding, ZoneId zone) {
        SecurityAcknowledgement said = finding.acknowledgement();
        return new SecurityRow(finding.id(), finding.level() == SecurityCheck.Level.HIGH, finding.state(), finding.risk(),
                finding.action(), said == null ? null : said.reason(), said == null ? null : said.by(),
                said == null ? null : TimeLabel.of(said.at(), zone),
                said == null || finding.acknowledged() ? null : said.state());
    }
}
