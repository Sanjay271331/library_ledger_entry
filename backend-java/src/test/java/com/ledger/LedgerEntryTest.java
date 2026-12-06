package com.ledger;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LedgerEntryTest {

    @Test
    void toSheetRowReturnsNineColumnsInExactOrder() {
        Student student = new Student("A1B2C3D4", "1RV23CS001", "Aarav Sharma", "aarav@example.edu", "CSE");
        LedgerEntry entry = new LedgerEntry(2, 1, "2026-12-06", student, "09:10:00", null, "IN_LAB", null);

        List<Object> row = entry.toSheetRow();
        assertEquals(9, row.size());
        assertEquals(1, row.get(0));
        assertEquals("2026-12-06", row.get(1));
        assertEquals("1RV23CS001", row.get(2));
        assertEquals("Aarav Sharma", row.get(3));
        assertEquals("aarav@example.edu", row.get(4));
        assertEquals("09:10:00", row.get(5));
        assertEquals("", row.get(6));
        assertEquals("IN_LAB", row.get(7));
        assertEquals("", row.get(8));
    }

    @Test
    void markExitSetsOutTimeAndExitedStatus() {
        Student student = new Student("11223344", "1RV23EC014", "Diya Nair", "diya@example.edu", "ECE");
        LedgerEntry entry = new LedgerEntry(3, 2, "2026-12-06", student, "10:00:00", "", "IN_LAB", "");

        entry.markExit("17:45:00");
        assertEquals("17:45:00", entry.getOutTime());
        assertEquals("EXITED", entry.getStatus());

        List<Object> row = entry.toSheetRow();
        assertEquals("17:45:00", row.get(6));
        assertEquals("EXITED", row.get(7));
    }
}
