package dev.omatheusmesmo.qlawkus.tools.google.sheets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class SheetsApprovalSummaryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void writingNamesTheRangeAndNeverTheValues() throws Exception {
        ApprovalEffect effect = describe("writeSheet",
                "{\"spreadsheetId\":\"s1\",\"range\":\"Sheet1!A1:D5\",\"values\":\"key,SECRET-123\"}");

        assertEquals("Approve writing to a spreadsheet?", effect.title());
        assertEquals("Overwrite Sheet1!A1:D5 in a spreadsheet", effect.summary());
        assertEquals("Write", effect.approveLabel());
        assertEquals("Don't write", effect.denyLabel());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void updatingACellNamesItAndNeverTheValue() throws Exception {
        ApprovalEffect effect = describe("updateCell",
                "{\"spreadsheetId\":\"s1\",\"cell\":\"Sheet1!B2\",\"value\":\"SECRET-123\"}");

        assertEquals("Change the cell Sheet1!B2 in a spreadsheet", effect.summary());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void appendingNamesTheTable() throws Exception {
        ApprovalEffect effect = describe("appendRows",
                "{\"spreadsheetId\":\"s1\",\"range\":\"Expenses!A:D\",\"rows\":\"a,SECRET\"}");

        assertEquals("Add rows to Expenses!A:D in a spreadsheet", effect.summary());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void anotherToolIsNotDescribed() throws Exception {
        assertEquals(Optional.empty(), SheetsSummaries.TABLE.describe("readSheet", JSON.readTree("{}")));
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("writeSheet", "{\"range\":\"A1:B2\"}",
                new ApprovalEffect("Aprovar a escrita em uma planilha?",
                        "Sobrescrever A1:B2 em uma planilha", "Escrever", "Não escrever"));
        assertPortuguese("updateCell", "{\"cell\":\"C3\"}",
                new ApprovalEffect("Aprovar a mudança de uma planilha?",
                        "Mudar a célula C3 em uma planilha", "Mudar", "Não mudar"));
        assertPortuguese("appendRows", "{\"range\":\"A:C\"}",
                new ApprovalEffect("Aprovar a adição de linhas a uma planilha?",
                        "Adicionar linhas em A:C em uma planilha", "Adicionar", "Não adicionar"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, SheetsSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return SheetsSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
