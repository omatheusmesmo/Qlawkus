package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.cognition.SkillLimit;
import dev.omatheusmesmo.qlawkus.cognition.SkillMerges;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Exercises the management pages (memory, skills, cognition) over HTTP, database-free. Proves the
 * hybrid design: the pages render rich read views from the client-side stores and wire the mutating
 * actions to the existing admin endpoints, and the cognition page is gated by the baked manifest
 * (this markdown-only module does not compose cognition.pgvector, so it shows "not available").
 */
@QuarkusTest
class ManagementConsoleTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";

    @Inject
    SkillStore skills;

    @Test
    void pages_requireAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/memory");
        ConsoleAuth.assertRequiresLogin("/console/skills");
        ConsoleAuth.assertRequiresLogin("/console/cognition");
        ConsoleAuth.assertRequiresLogin("/console/cognition/another-agent");
    }

    @Test
    void memoryPage_rendersReadViewAndActions() {
        ConsoleAuth.session()
                .when().get("/console/memory")
                .then().statusCode(200)
                .body(containsString("<h1>Memory</h1>"))
                .body(containsString("hx-post=\"/api/admin/memory/review\""))
                .body(containsString("hx-post=\"/api/admin/memory/curate\""))
                .body(containsString("hx-delete=\"/api/admin/memory?all=true\""));
    }

    @Test
    void skillsPage_rendersTableAndActions() {
        ConsoleAuth.session()
                .when().get("/console/skills")
                .then().statusCode(200)
                .body(containsString("<h1>Skills</h1>"))
                .body(containsString("hx-post=\"/api/admin/skills/curate\""))
                .body(containsString("hx-post=\"/api/admin/skills/lifecycle\""));
    }

    @Test
    void theSkillsPageSaysWhenThereAreTooManyToLearnMore() {
        ConsoleAuth.session().when().get("/console/skills").then().statusCode(200)
                .body(not(containsString("id=\"skill-limit\"")));

        SkillLimit limit = mock(SkillLimit.class);
        when(limit.isReached()).thenReturn(true);
        QuarkusMock.installMockForType(limit, SkillLimit.class);

        ConsoleAuth.session().when().get("/console/skills").then().statusCode(200)
                .body(containsString("There are 100 skills or more"));
    }

    @Test
    void aProposedSkillIsReadAndAcceptedOnTheSkillsPage() {
        skills.learn(new Skill("proposed-skill", "An example", "1. Do <b>this</b>"));
        try {
            ConsoleAuth.session().when().get("/console/skills").then().statusCode(200)
                    .body(containsString("Proposed by the agent"))
                    .body(containsString("data-skill=\"proposed-skill\" data-state=\"proposed\""))
                    .body(containsString("1. Do &lt;b&gt;this&lt;/b&gt;"))
                    .body(containsString("hx-post=\"/api/admin/skills/proposed-skill/accept\""));
            ConsoleAuth.session().when().get("/console/overview/memory").then().statusCode(200)
                    .body(containsString("data-proposals=\"1\""));

            skills.accept("proposed-skill");

            ConsoleAuth.session().when().get("/console/skills").then().statusCode(200)
                    .body(containsString("data-skill=\"proposed-skill\" data-state=\"local\""))
                    .body(containsString("Learned from a conversation"))
                    .body(not(containsString("Proposed by the agent")));
        } finally {
            skills.delete("proposed-skill");
        }
    }

    @Test
    void aSkillOfAnotherAgentIsNotShownAsOneTheAgentProposes() {
        skills.propose(new Skill("brought-skill", "An example", "1. Do <b>this</b>"));
        try {
            ConsoleAuth.session().when().get("/console/skills").then().statusCode(200)
                    .body(containsString("Brought from another agent"))
                    .body(not(containsString("Proposed by the agent")))
                    .body(containsString("data-skill=\"brought-skill\" data-state=\"proposed\""))
                    .body(containsString("1. Do &lt;b&gt;this&lt;/b&gt;"))
                    .body(containsString("hx-post=\"/api/admin/skills/brought-skill/accept\""));
        } finally {
            skills.delete("brought-skill");
        }
    }

    @Test
    void aMergedSkillSaysWhatItReplacesAndAnArchivedOneCanBeRestored() {
        skills.learn(new Skill("merged-skill", "An example", "1. Do it"));
        skills.save(new Skill("old-skill", "An example", "1. Do it"), SkillCreator.AGENT);
        try {
            SkillMerges merges = mock(SkillMerges.class);
            when(merges.replacedBy("merged-skill")).thenReturn(List.of("old-skill", "older-skill"));
            when(merges.replacementOf("old-skill")).thenReturn(Optional.of("merged-skill"));
            QuarkusMock.installMockForType(merges, SkillMerges.class);

            ConsoleAuth.session().when().get("/console/skills").then().statusCode(200)
                    .body(containsString("Written by the agent to replace old-skill, older-skill"))
                    .body(not(containsString("Replaced by")))
                    .body(containsString("hx-post=\"/api/admin/skills/old-skill/pin?pinned=true\""));

            skills.setArchived("old-skill", true);

            ConsoleAuth.session().when().get("/console/skills").then().statusCode(200)
                    .body(containsString("Replaced by <span class=\"chip mono\">merged-skill</span>"))
                    .body(containsString("hx-post=\"/api/admin/skills/old-skill/archive?archived=false\""));
        } finally {
            skills.delete("merged-skill");
            skills.delete("old-skill");
        }
    }

    @Test
    void cognitionPage_showsUnavailableInMarkdownBuild() {
        ConsoleAuth.session()
                .when().get("/console/cognition")
                .then().statusCode(200)
                .body(containsString("<h1>Cognition</h1>"))
                .body(containsString("Not available"));
    }

    @Test
    void cognitionPage_offersTheArchiveInEveryBuild() {
        ConsoleAuth.session()
                .when().get("/console/cognition")
                .then().statusCode(200)
                .body(containsString("action=\"/api/admin/export\""))
                .body(containsString("data-upload-limit=\"10485760\""));
    }

    @Test
    void sharedNav_linksTheManagementPages() {
        ConsoleAuth.session()
                .when().get("/console/memory")
                .then().statusCode(200)
                .body(containsString("href=\"/console/skills\""))
                .body(containsString("href=\"/console/cognition\""));
    }
}
