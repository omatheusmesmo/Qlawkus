package dev.omatheusmesmo.qlawkus.tools.skillhub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class SkillHubSecurityChecksTest {

    @Test
    void installingWithoutAskingIsAFindingOnlyWhileTheHubIsOn() {
        assertEquals(Optional.of("approval-mode=yolo"), finding(true, SkillHubConfig.ApprovalMode.YOLO));
        assertEquals(Optional.empty(), finding(false, SkillHubConfig.ApprovalMode.YOLO));
        assertEquals(Optional.empty(), finding(true, SkillHubConfig.ApprovalMode.HITL));
    }

    private static Optional<String> finding(boolean enabled, SkillHubConfig.ApprovalMode mode) {
        SkillHubConfig config = mock(SkillHubConfig.class);
        when(config.enabled()).thenReturn(enabled);
        when(config.approvalMode()).thenReturn(mode);
        return new SkillHubSecurityChecks(config).checks().getFirst().finding().get();
    }
}
