package com.ledger;

import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.model.AppendValuesResponse;
import com.google.api.services.sheets.v4.model.ValueRange;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@link DatabaseRepository} implementation backed by Google Sheets API v4 ({@code Digital_Student_Ledger}).
 */
public class GoogleSheetsRepository implements DatabaseRepository {
    public static final String STUDENT_MASTER_SHEET = "Student_Master";
    public static final String LEDGER_LOG_SHEET = "Ledger_Log";
    private static final String VALUE_INPUT_RAW = "RAW";
    private static final Pattern UPDATED_RANGE_ROW_PATTERN = Pattern.compile("![A-Z]+(\\d+)");

    private final Sheets sheets;
    private final String spreadsheetId;
    private final Map<String, Student> studentCacheByUid = new ConcurrentHashMap<>();
    private final Map<String, Student> studentCacheByUsn = new ConcurrentHashMap<>();

    public GoogleSheetsRepository(Sheets sheets, String spreadsheetId) {
        if (sheets == null) {
            throw new IllegalArgumentException("Sheets client must not be null");
        }
        String resolvedId = (spreadsheetId == null || spreadsheetId.isBlank())
                ? System.getenv("SPREADSHEET_ID")
                : spreadsheetId.trim();
        if (resolvedId == null || resolvedId.isBlank()) {
            throw new IllegalArgumentException("Spreadsheet ID is required (argument or SPREADSHEET_ID env var)");
        }
        this.sheets = sheets;
        this.spreadsheetId = resolvedId;
        reloadStudents();
    }

    @Override
    public Optional<Student> findStudentByRfid(String uid) {
        String normalized = ProtocolCodec.normalizeUid(uid);
        if (normalized.isEmpty()) {
            return Optional.empty();
        }
        return Optional.ofNullable(studentCacheByUid.get(normalized));
    }

    @Override
    public final void reloadStudents() {
        try {
            ValueRange response = sheets.spreadsheets().values()
                    .get(spreadsheetId, STUDENT_MASTER_SHEET + "!A2:E")
                    .execute();
            List<List<Object>> rows = response.getValues();

            Map<String, Student> byUid = new ConcurrentHashMap<>();
            Map<String, Student> byUsn = new ConcurrentHashMap<>();
            if (rows != null) {
                for (List<Object> row : rows) {
                    String uid = ProtocolCodec.normalizeUid(cellAsString(row, 0));
                    String usn = cellAsString(row, 1);
                    String name = cellAsString(row, 2);
                    String email = cellAsString(row, 3);
                    String department = cellAsString(row, 4);
                    if (!uid.isEmpty()) {
                        Student student = new Student(uid, usn, name, email, department);
                        byUid.put(uid, student);
                        if (!usn.isEmpty()) {
                            byUsn.put(usn.toUpperCase(), student);
                        }
                    }
                }
            }
            studentCacheByUid.clear();
            studentCacheByUid.putAll(byUid);
            studentCacheByUsn.clear();
            studentCacheByUsn.putAll(byUsn);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to reload Student_Master from Google Sheets", e);
        }
    }

    @Override
    public Optional<LedgerEntry> findActiveEntryByUsn(String usn, String date) {
        if (usn == null || date == null) {
            return Optional.empty();
        }
        String targetUsn = usn.trim();
        List<LedgerEntry> entries = readAllLedgerEntries();
        for (int i = entries.size() - 1; i >= 0; i--) {
            LedgerEntry entry = entries.get(i);
            if (entry.getDate().equals(date)
                    && entry.getStudent() != null
                    && entry.getStudent().getUsn().equalsIgnoreCase(targetUsn)
                    && ProtocolCodec.SHEET_IN_LAB.equals(entry.getStatus())) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    @Override
    public int getNextSerialNumber() {
        try {
            ValueRange response = sheets.spreadsheets().values()
                    .get(spreadsheetId, LEDGER_LOG_SHEET + "!A2:A")
                    .execute();
            List<List<Object>> rows = response.getValues();
            if (rows == null || rows.isEmpty()) {
                return 1;
            }
            int lastSlNo = 0;
            for (List<Object> row : rows) {
                String raw = cellAsString(row, 0);
                if (!raw.isEmpty()) {
                    try {
                        lastSlNo = Integer.parseInt(raw);
                    } catch (NumberFormatException ignored) {
                        // Ignore malformed non-numeric rows and continue scanning.
                    }
                }
            }
            return lastSlNo + 1;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read next serial number from Ledger_Log", e);
        }
    }

    @Override
    public void insertNewEntry(LedgerEntry entry) {
        if (entry == null) {
            return;
        }
        try {
            ValueRange body = new ValueRange().setValues(List.of(entry.toSheetRow()));
            AppendValuesResponse result = sheets.spreadsheets().values()
                    .append(spreadsheetId, LEDGER_LOG_SHEET + "!A:I", body)
                    .setValueInputOption(VALUE_INPUT_RAW)
                    .setInsertDataOption("INSERT_ROWS")
                    .execute();
            if (result.getUpdates() != null && result.getUpdates().getUpdatedRange() != null) {
                Matcher matcher = UPDATED_RANGE_ROW_PATTERN.matcher(result.getUpdates().getUpdatedRange());
                if (matcher.find()) {
                    entry.assignRowIndex(Integer.parseInt(matcher.group(1)));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to insert new entry into Ledger_Log", e);
        }
    }

    @Override
    public void updateExitTime(LedgerEntry entry) {
        if (entry == null || entry.getRowIndex() <= 1) {
            throw new IllegalArgumentException("Valid 1-based sheet rowIndex (> 1) is required to update exit time");
        }
        String range = LEDGER_LOG_SHEET + "!G" + entry.getRowIndex() + ":H" + entry.getRowIndex();
        ValueRange body = new ValueRange().setValues(List.of(List.of(entry.getOutTime(), entry.getStatus())));
        try {
            sheets.spreadsheets().values()
                    .update(spreadsheetId, range, body)
                    .setValueInputOption(VALUE_INPUT_RAW)
                    .execute();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to update exit time in Ledger_Log", e);
        }
    }

    @Override
    public List<LedgerEntry> findAllActiveEntries(String date) {
        List<LedgerEntry> active = new ArrayList<>();
        if (date == null) {
            return active;
        }
        for (LedgerEntry entry : readAllLedgerEntries()) {
            if (date.equals(entry.getDate()) && ProtocolCodec.SHEET_IN_LAB.equals(entry.getStatus())) {
                active.add(entry);
            }
        }
        return active;
    }

    @Override
    public void markAlertSent(LedgerEntry entry) {
        if (entry == null || entry.getRowIndex() <= 1) {
            throw new IllegalArgumentException("Valid 1-based sheet rowIndex (> 1) is required to mark alert sent");
        }
        String range = LEDGER_LOG_SHEET + "!I" + entry.getRowIndex();
        ValueRange body = new ValueRange().setValues(List.of(List.of("YES")));
        try {
            sheets.spreadsheets().values()
                    .update(spreadsheetId, range, body)
                    .setValueInputOption(VALUE_INPUT_RAW)
                    .execute();
            entry.markAlertSentFlag();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to mark Alert_Sent in Ledger_Log", e);
        }
    }

    private List<LedgerEntry> readAllLedgerEntries() {
        try {
            ValueRange response = sheets.spreadsheets().values()
                    .get(spreadsheetId, LEDGER_LOG_SHEET + "!A2:I")
                    .execute();
            List<List<Object>> rows = response.getValues();
            List<LedgerEntry> entries = new ArrayList<>();
            if (rows == null) {
                return entries;
            }
            for (int i = 0; i < rows.size(); i++) {
                List<Object> row = rows.get(i);
                int rowIndex = i + 2; // Data starts at row 2
                int slNo = parseSlNo(cellAsString(row, 0));
                String date = cellAsString(row, 1);
                String usn = cellAsString(row, 2);
                String name = cellAsString(row, 3);
                String email = cellAsString(row, 4);
                String inTime = cellAsString(row, 5);
                String outTime = cellAsString(row, 6);
                String status = cellAsString(row, 7);
                String alertSent = cellAsString(row, 8);

                Student cached = usn.isEmpty() ? null : studentCacheByUsn.get(usn.toUpperCase());
                Student student = cached != null
                        ? cached
                        : new Student("", usn, name, email, "");
                entries.add(new LedgerEntry(rowIndex, slNo, date, student, inTime, outTime, status, alertSent));
            }
            return entries;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read Ledger_Log from Google Sheets", e);
        }
    }

    private static String cellAsString(List<Object> row, int index) {
        if (row == null || index >= row.size() || row.get(index) == null) {
            return "";
        }
        return String.valueOf(row.get(index)).trim();
    }

    private static int parseSlNo(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
