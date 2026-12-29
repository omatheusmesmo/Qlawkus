package dev.omatheusmesmo.qlawkus.tools.google.sheets;

import java.io.IOException;
import java.io.StringReader;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.ProcessingException;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.eclipse.microprofile.rest.client.inject.RestClient;

import com.fasterxml.jackson.databind.JsonNode;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.Logged;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.http.TransientHttpException;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiDiagnostics;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiExecutor;
import dev.omatheusmesmo.qlawkus.tools.google.sheets.model.AppendValuesResponse;
import dev.omatheusmesmo.qlawkus.tools.google.sheets.model.SheetValues;
import dev.omatheusmesmo.qlawkus.tools.google.sheets.model.UpdateValuesRequest;
import dev.omatheusmesmo.qlawkus.tools.google.sheets.model.UpdateValuesResponse;
import io.quarkus.arc.NoClassInterceptors;
import io.quarkus.logging.Log;

@QlawTool
@ApplicationScoped
@Logged
public class SheetsTool implements ApprovalSummary, ConditionalTool {

    private static final String INSERT_ROWS = "INSERT_ROWS";
    private static final String APPEND_RESULT_UNKNOWN = "The append result is unknown. Check the sheet before retrying.";

    private final GoogleSheetsConfig config;
    private final GoogleSheetsRestClient sheetsClient;
    private final GoogleApiExecutor apiExecutor;

    @Inject
    public SheetsTool(GoogleSheetsConfig config, @RestClient GoogleSheetsRestClient sheetsClient,
            GoogleApiExecutor apiExecutor) {
        this.config = config;
        this.sheetsClient = sheetsClient;
        this.apiExecutor = apiExecutor;
    }

    @Override
    @NoClassInterceptors
    public boolean isUsable() {
        return apiExecutor.connected();
    }

    @Tool("Read data from a Google Sheets range. Provide spreadsheet ID and A1 notation range (e.g. 'Sheet1!A1:D10').")
    public String readSheet(
            @P("Spreadsheet ID from the Google Sheets URL") String spreadsheetId,
            @P("Cell range in A1 notation, e.g. 'Sheet1!A1:D10'") String range) {

        try {
            SheetValues result = apiExecutor.executeWithAuthRetry(GoogleSheetsScopes.ALL,
                    () -> sheetsClient.getValues(spreadsheetId, range));

            if (result.values() == null || result.values().isEmpty()) {
                return "No data found in range " + range + ".";
            }

            StringBuilder output = new StringBuilder("Range: ").append(result.range()).append("\n");

            for (List<String> row : result.values()) {
                output.append(row.stream().map(v -> v != null ? v : "").collect(Collectors.joining(" | ")));
                output.append("\n");
            }

            return UntrustedFrame.render("sheets", spreadsheetId + " " + range, null, output.toString().trim(),
                    UntrustedFrame.MAX_CHARS);
        } catch (Exception e) {
            Log.errorf(e, "Failed to read sheet %s range %s: %s", spreadsheetId, range, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("read Google Sheet", e);
        }
    }

    @Tool("Write data to a Google Sheets range. Provide spreadsheet ID, A1 notation range, and values as rows.")
    public String writeSheet(
            @P("Spreadsheet ID from the Google Sheets URL") String spreadsheetId,
            @P("Target cell range in A1 notation, e.g. 'Sheet1!A1:D5'") String range,
            @P("Data rows as comma-separated values, one row per line. E.g. 'Name,Age\\nAlice,30'") String values) {

        try {
            List<List<String>> rows = parseValues(values);
            UpdateValuesRequest request = new UpdateValuesRequest(rows);

            UpdateValuesResponse response = apiExecutor.executeWithAuthRetry(GoogleSheetsScopes.ALL,
                    () -> sheetsClient.updateValues(spreadsheetId, range, config.valueInputOption(), request));

            return String.format("Updated %d cells across %d rows, %d columns.",
                    response.updatedCells(), response.updatedRows(), response.updatedColumns());
        } catch (Exception e) {
            Log.errorf(e, "Failed to write sheet %s range %s: %s", spreadsheetId, range, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("write Google Sheet", e);
        }
    }

    @ToolAccess(AccessClass.CREATE)
    @Tool("Append rows to the end of a Google Sheets table, after its last row with data. Provide spreadsheet ID, a table range such as 'Expenses!A:D', and the rows as comma-separated values, one row per line.")
    public String appendRows(
            @P("Spreadsheet ID from the Google Sheets URL") String spreadsheetId,
            @P("Table range in A1 notation, e.g. 'Expenses!A:D'") String range,
            @P("Data rows as comma-separated values, one row per line. E.g. 'Alice,30\\nBob,25'") String rows) {

        try {
            UpdateValuesRequest request = new UpdateValuesRequest(parseValues(rows));

            AppendValuesResponse response = apiExecutor.executeWithAuthRetry(GoogleSheetsScopes.ALL,
                    () -> sheetsClient.appendValues(spreadsheetId, range, config.valueInputOption(), INSERT_ROWS, request));

            var updates = response == null ? null : response.updates();
            if (updates == null || updates.updatedRange() == null || updates.updatedRows() <= 0) {
                return APPEND_RESULT_UNKNOWN;
            }
            return String.format("Appended %d row(s) to %s.", updates.updatedRows(), updates.updatedRange());
        } catch (TransientHttpException | ProcessingException e) {
            return APPEND_RESULT_UNKNOWN;
        } catch (Exception e) {
            Log.errorf(e, "Failed to append rows to sheet %s range %s", spreadsheetId, range);
            return GoogleApiDiagnostics.diagnose("append rows to Google Sheet", e);
        }
    }

    @Tool("Update a single cell in Google Sheets. Provide spreadsheet ID, cell reference (e.g. 'Sheet1!B2'), and the new value.")
    public String updateCell(
            @P("Spreadsheet ID from the Google Sheets URL") String spreadsheetId,
            @P("Cell reference in A1 notation, e.g. 'Sheet1!B2'") String cell,
            @P("New value for the cell") String value) {

        try {
            UpdateValuesRequest request = new UpdateValuesRequest(
                    Collections.singletonList(Collections.singletonList(value)));

            UpdateValuesResponse response = apiExecutor.executeWithAuthRetry(GoogleSheetsScopes.ALL,
                    () -> sheetsClient.updateValues(spreadsheetId, cell, config.valueInputOption(), request));

            return String.format("Cell %s updated. %d cell changed.", cell, response.updatedCells());
        } catch (Exception e) {
            Log.errorf(e, "Failed to update cell %s in sheet %s: %s", cell, spreadsheetId, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("update Google Sheet cell", e);
        }
    }

    private List<List<String>> parseValues(String values) throws IOException {
        if (values.isEmpty()) {
            return List.of(List.of(""));
        }
        CSVFormat format = CSVFormat.RFC4180.builder().setIgnoreSurroundingSpaces(true).get();
        try (CSVParser parser = format.parse(new StringReader(values))) {
            return parser.getRecords().stream().map(CSVRecord::toList).toList();
        }
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return SheetsSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return SheetsSummaries.TABLE.describe(toolName, arguments, language);
    }
}
