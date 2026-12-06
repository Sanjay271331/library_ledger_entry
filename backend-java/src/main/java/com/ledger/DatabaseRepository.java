package com.ledger;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for student lookup and attendance ledger operations.
 */
public interface DatabaseRepository {
    Optional<Student> findStudentByRfid(String uid);

    void reloadStudents();

    Optional<LedgerEntry> findActiveEntryByUsn(String usn, String date);

    int getNextSerialNumber();

    void insertNewEntry(LedgerEntry entry);

    void updateExitTime(LedgerEntry entry);

    List<LedgerEntry> findAllActiveEntries(String date);

    void markAlertSent(LedgerEntry entry);
}
