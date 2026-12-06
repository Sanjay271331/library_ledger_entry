package com.ledger;

import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.model.AddSheetRequest;
import com.google.api.services.sheets.v4.model.BatchUpdateSpreadsheetRequest;
import com.google.api.services.sheets.v4.model.CellData;
import com.google.api.services.sheets.v4.model.CellFormat;
import com.google.api.services.sheets.v4.model.GridRange;
import com.google.api.services.sheets.v4.model.NumberFormat;
import com.google.api.services.sheets.v4.model.RepeatCellRequest;
import com.google.api.services.sheets.v4.model.Request;
import com.google.api.services.sheets.v4.model.Sheet;
import com.google.api.services.sheets.v4.model.SheetProperties;
import com.google.api.services.sheets.v4.model.Spreadsheet;
import com.google.api.services.sheets.v4.model.ValueRange;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One-time setup CLI to initialize {@code Student_Master} and {@code Ledger_Log} tabs,
 * headers, Plain Text column formatting, and optional sample student rows.
 *
 * Usage: {@code SetupTool [credentialsPath] [spreadsheetId] [--samples]}
 */
public class SetupTool {
    private static final List<Object> STUDENT_MASTER_HEADERS = List.of(
            "RFID_UID", "USN", "Student_Name", "Student_Email", "Department"
    );
    private static final List<Object> LEDGER_LOG_HEADERS = List.of(
            "Sl_No", "Date", "USN", "Student_Name", "Student_Email", "In_Time", "Out_Time", "Status", "Alert_Sent"
    );

    public static void main(String[] args) throws Exception {
        String credsPath = SheetsClientFactory.DEFAULT_CREDENTIALS_PATH;
        String spreadsheetId = System.getenv("SPREADSHEET_ID");
        boolean insertSamples = false;

        List<String> positional = new ArrayList<>();
        for (String arg : args) {
            if ("--samples".equalsIgnoreCase(arg)) {
                insertSamples = true;
            } else {
                positional.add(arg);
            }
        }
        if (positional.size() >= 1 && !positional.get(0).isBlank()) {
            credsPath = positional.get(0).trim();
        }
        if (positional.size() >= 2 && !positional.get(1).isBlank()) {
            spreadsheetId = positional.get(1).trim();
        }
        if (spreadsheetId == null || spreadsheetId.isBlank()) {
            throw new IllegalArgumentException(
                    "Spreadsheet ID must be passed as arg 1 or SPREADSHEET_ID environment variable");
        }

        Sheets sheets = SheetsClientFactory.create(credsPath);
        initializeSpreadsheet(sheets, spreadsheetId, insertSamples);
    }

    public static void initializeSpreadsheet(Sheets sheets, String spreadsheetId, boolean insertSamples)
            throws IOException {
        Map<String, Integer> sheetIds = fetchSheetIds(sheets, spreadsheetId);
        List<Request> addRequests = new ArrayList<>();

        if (!sheetIds.containsKey(GoogleSheetsRepository.STUDENT_MASTER_SHEET)) {
            addRequests.add(new Request().setAddSheet(new AddSheetRequest()
                    .setProperties(new SheetProperties().setTitle(GoogleSheetsRepository.STUDENT_MASTER_SHEET))));
        }
        if (!sheetIds.containsKey(GoogleSheetsRepository.LEDGER_LOG_SHEET)) {
            addRequests.add(new Request().setAddSheet(new AddSheetRequest()
                    .setProperties(new SheetProperties().setTitle(GoogleSheetsRepository.LEDGER_LOG_SHEET))));
        }

        if (!addRequests.isEmpty()) {
            sheets.spreadsheets()
                    .batchUpdate(spreadsheetId, new BatchUpdateSpreadsheetRequest().setRequests(addRequests))
                    .execute();
            sheetIds = fetchSheetIds(sheets, spreadsheetId);
        }

        ensureHeaders(sheets, spreadsheetId, GoogleSheetsRepository.STUDENT_MASTER_SHEET + "!A1:E1",
                STUDENT_MASTER_HEADERS);
        ensureHeaders(sheets, spreadsheetId, GoogleSheetsRepository.LEDGER_LOG_SHEET + "!A1:I1",
                LEDGER_LOG_HEADERS);

        List<Request> formatRequests = new ArrayList<>();
        Integer studentMasterId = sheetIds.get(GoogleSheetsRepository.STUDENT_MASTER_SHEET);
        Integer ledgerLogId = sheetIds.get(GoogleSheetsRepository.LEDGER_LOG_SHEET);

        if (studentMasterId != null) {
            // Columns A (0: RFID_UID) and B (1: USN) as Plain Text
            formatRequests.add(plainTextColumnRequest(studentMasterId, 0));
            formatRequests.add(plainTextColumnRequest(studentMasterId, 1));
        }
        if (ledgerLogId != null) {
            // Columns B (1: Date), F (5: In_Time), G (6: Out_Time) as Plain Text
            formatRequests.add(plainTextColumnRequest(ledgerLogId, 1));
            formatRequests.add(plainTextColumnRequest(ledgerLogId, 5));
            formatRequests.add(plainTextColumnRequest(ledgerLogId, 6));
        }

        if (!formatRequests.isEmpty()) {
            sheets.spreadsheets()
                    .batchUpdate(spreadsheetId, new BatchUpdateSpreadsheetRequest().setRequests(formatRequests))
                    .execute();
        }

        if (insertSamples) {
            insertSampleStudentsIfEmpty(sheets, spreadsheetId);
        }

        System.out.println("Spreadsheet setup complete for ID: " + spreadsheetId);
    }

    private static Map<String, Integer> fetchSheetIds(Sheets sheets, String spreadsheetId) throws IOException {
        Spreadsheet spreadsheet = sheets.spreadsheets().get(spreadsheetId).execute();
        Map<String, Integer> map = new HashMap<>();
        if (spreadsheet.getSheets() != null) {
            for (Sheet sheet : spreadsheet.getSheets()) {
                SheetProperties props = sheet.getProperties();
                if (props != null && props.getTitle() != null && props.getSheetId() != null) {
                    map.put(props.getTitle(), props.getSheetId());
                }
            }
        }
        return map;
    }

    private static void ensureHeaders(Sheets sheets, String spreadsheetId, String range, List<Object> headers)
            throws IOException {
        ValueRange existing = sheets.spreadsheets().values().get(spreadsheetId, range).execute();
        if (existing.getValues() == null || existing.getValues().isEmpty()) {
            sheets.spreadsheets().values()
                    .update(spreadsheetId, range, new ValueRange().setValues(List.of(headers)))
                    .setValueInputOption("RAW")
                    .execute();
        }
    }

    private static Request plainTextColumnRequest(int sheetId, int columnIndex) {
        return new Request().setRepeatCell(new RepeatCellRequest()
                .setRange(new GridRange()
                        .setSheetId(sheetId)
                        .setStartColumnIndex(columnIndex)
                        .setEndColumnIndex(columnIndex + 1))
                .setCell(new CellData().setUserEnteredFormat(
                        new CellFormat().setNumberFormat(new NumberFormat().setType("TEXT"))))
                .setFields("userEnteredFormat.numberFormat"));
    }

    private static void insertSampleStudentsIfEmpty(Sheets sheets, String spreadsheetId) throws IOException {
        ValueRange existing = sheets.spreadsheets().values()
                .get(spreadsheetId, GoogleSheetsRepository.STUDENT_MASTER_SHEET + "!A2:E")
                .execute();
        if (existing.getValues() != null && !existing.getValues().isEmpty()) {
            System.out.println("Student_Master already has rows; skipping --samples insertion.");
            return;
        }
        List<List<Object>> samples = List.of(
                List.of("A1B2C3D4", "1RV23CS001", "Aarav Sharma", "aarav.sharma@example.edu", "CSE"),
                List.of("11223344", "1RV23EC014", "Diya Nair", "diya.nair@example.edu", "ECE"),
                List.of("DEADBEEF", "1RV23ME022", "Rohan Kulkarni", "rohan.kulkarni@example.edu", "ME")
        );
        sheets.spreadsheets().values()
                .append(spreadsheetId, GoogleSheetsRepository.STUDENT_MASTER_SHEET + "!A:E",
                        new ValueRange().setValues(samples))
                .setValueInputOption("RAW")
                .setInsertDataOption("INSERT_ROWS")
                .execute();
        System.out.println("Inserted 3 sample students into Student_Master.");
    }
}
