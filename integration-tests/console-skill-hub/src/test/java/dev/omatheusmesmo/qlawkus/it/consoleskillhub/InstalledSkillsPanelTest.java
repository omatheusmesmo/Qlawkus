package dev.omatheusmesmo.qlawkus.it.consoleskillhub;

import static dev.omatheusmesmo.qlawkus.it.consoleskillhub.PanelSupport.postJson;
import static dev.omatheusmesmo.qlawkus.it.consoleskillhub.PanelSupport.postText;
import static dev.omatheusmesmo.qlawkus.it.consoleskillhub.PanelSupport.skillMd;
import static dev.omatheusmesmo.qlawkus.it.consoleskillhub.PanelSupport.stubSkill;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.tools.skillhub.SkillHubConfig;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The installed-skills list: a link-installed skill shows its recorded source and install time and offers
 * update and uninstall, a pasted skill has no source to update from, and skill text is escaped on the page.
 */
@QuarkusTest
@ConnectWireMock
class InstalledSkillsPanelTest {

    @Inject
    SkillHubConfig config;

    @Inject
    SkillStore skillStore;

    WireMock wiremock;

    @BeforeEach
    void resetSources() {
        wiremock.resetToDefaultMappings();
        skillStore.index().forEach(skill -> skillStore.delete(skill.name()));
    }

    @Test
    void aLinkInstalledSkillShowsItsSourceAndOffersUpdateAndUninstall() {
        stubSkill(wiremock, "/panel/linked/SKILL.md", skillMd("linked-panel", "Linked from a URL"));
        String source = config.baseUrl() + "/panel/linked/SKILL.md";
        postJson("install", "{\"source\":\"" + source + "\"}").then().statusCode(200);

        PanelSupport.consoleSession()
                .when().get("/console/skills/install")
                .then().statusCode(200)
                .body(containsString("linked-panel"))
                .body(containsString(source))
                .body(containsString("hx-post=\"/api/admin/skills/install/update/linked-panel\""))
                .body(containsString("hx-delete=\"/api/admin/skills/linked-panel\""));
    }

    @Test
    void aPastedSkillHasNoSourceAndNoUpdateAction() {
        postText("install/text", skillMd("pasted-panel", "Pasted by hand")).then().statusCode(200);

        PanelSupport.consoleSession()
                .when().get("/console/skills/install")
                .then().statusCode(200)
                .body(containsString("pasted-panel"))
                .body(containsString("pasted or written by the agent"))
                .body(not(containsString("hx-post=\"/api/admin/skills/install/update/pasted-panel\"")));
    }

    @Test
    void aSkillWhoseFilesWereChangedSaysWhichAndCanBeAccepted() throws IOException {
        postText("install/text", skillMd("watched-panel", "Watched")).then().statusCode(200);
        String accept = "hx-post=\"/api/admin/skills/install/accept/watched-panel\"";
        PanelSupport.consoleSession().when().get("/console/skills/install").then().statusCode(200)
                .body(containsString("as they were installed")).body(not(containsString(accept)));
        skillStore.saveScripts("watched-panel", Map.of("run.sh", "echo hi".getBytes(StandardCharsets.UTF_8)), "example");
        Path scripts = skillStore.scriptsOf("watched-panel").orElseThrow().dir();
        Files.writeString(scripts.resolve("<b>odd.sh"), "echo other");

        PanelSupport.consoleSession().when().get("/console/skills/install").then().statusCode(200)
                .body(containsString("added scripts/?b?odd.sh")).body(containsString(accept));
    }

    @Test
    void theSkillCatalogueMarksInstalledSkillsApartFromLocalOnes() {
        stubSkill(wiremock, "/panel/catalogue/SKILL.md", skillMd("catalogue-linked", "Linked for the catalogue"));
        postJson("install", "{\"source\":\"" + config.baseUrl() + "/panel/catalogue/SKILL.md\"}").then().statusCode(200);
        postText("install/text", skillMd("catalogue-local", "Pasted for the catalogue")).then().statusCode(200);

        PanelSupport.consoleSession()
                .when().get("/console/skills")
                .then().statusCode(200)
                .body(containsString("data-skill=\"catalogue-linked\" data-state=\"installed\""))
                .body(containsString("data-skill=\"catalogue-local\" data-state=\"local\""));
    }

    @Test
    void skillTextIsEscapedNeverRenderedAsMarkup() {
        postText("install/text", skillMd("markup-panel", "<img src=x onerror=alert(1)>")).then().statusCode(200);

        PanelSupport.consoleSession()
                .when().get("/console/skills/install")
                .then().statusCode(200)
                .body(containsString("&lt;img src=x onerror=alert(1)&gt;"))
                .body(not(containsString("<img src=x onerror=alert(1)>")));
    }
}
