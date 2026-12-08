package dev.omatheusmesmo.qlawkus.it.google;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tools.google.sheets.SheetsTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class SheetsWireMockTest {

    WireMock wiremock;

    @Inject
    GoogleCredentialFixture credentials;

    @BeforeEach
    void authorizeGoogle() {
        credentials.authorized();
    }

    @Inject
    @QlawTool
    SheetsTool sheetsTool;

    @Test
    void readSheet_returnsValues() {
        wiremock.register(WireMock.get(urlPathEqualTo("/v4/spreadsheets/sheet-1/values/Sheet1!A1:B2"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "range": "Sheet1!A1:B2",
                                  "values": [["Name", "Age"], ["Alice", "30"]]
                                }
                                """)));

        String result = sheetsTool.readSheet("sheet-1", "Sheet1!A1:B2");

        assertTrue(result.contains("Alice"), "Should contain cell value. Got: " + result);
    }

    @Test
    void writeSheet_returnsUpdateCount() {
        wiremock.register(WireMock.put(urlPathEqualTo("/v4/spreadsheets/sheet-1/values/Sheet1!A1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "updatedCells": 1,
                                  "updatedRows": 1,
                                  "updatedColumns": 1
                                }
                                """)));

        String result = sheetsTool.writeSheet("sheet-1", "Sheet1!A1", "Header");

        assertTrue(result.contains("1 cells"), "Should report updated cells. Got: " + result);
    }

    @Test
    void updateCell_returnsSuccess() {
        wiremock.register(WireMock.put(urlPathEqualTo("/v4/spreadsheets/sheet-1/values/Sheet1!B2"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "updatedCells": 1,
                                  "updatedRows": 1,
                                  "updatedColumns": 1
                                }
                                """)));

        String result = sheetsTool.updateCell("sheet-1", "Sheet1!B2", "42");

        assertTrue(result.contains("updated"), "Should confirm update. Got: " + result);
    }

    @Test
    void appendRows_postsTheRowsToTheEndOfTheTableAndReportsTheUpdatedRange() {
        wiremock.register(WireMock.post(urlPathEqualTo("/v4/spreadsheets/sheet-1/values/Expenses!A:D:append"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"updates\":{\"updatedRange\":\"Expenses!A12:D13\",\"updatedRows\":2}}")));

        String result = sheetsTool.appendRows("sheet-1", "Expenses!A:D",
                "2026-11-30,Lunch,45.90,food\n2026-11-30,Taxi,22,transport");

        assertTrue(result.contains("Expenses!A12:D13"), "Should report the updated range. Got: " + result);
        wiremock.verifyThat(1, postRequestedFor(urlPathEqualTo("/v4/spreadsheets/sheet-1/values/Expenses!A:D:append"))
                .withQueryParam("valueInputOption", equalTo("USER_ENTERED"))
                .withQueryParam("insertDataOption", equalTo("INSERT_ROWS"))
                .withRequestBody(equalToJson("""
                        {"values":[
                          ["2026-11-30","Lunch","45.90","food"],
                          ["2026-11-30","Taxi","22","transport"]
                        ]}
                        """)));
    }
}
