package com.ledger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Offline {@link DatabaseRepository} backed by in-memory {@link List} collections.
 */
public class InMemoryRepository implements DatabaseRepository {
    private final List<Student> students = new ArrayList<>();
    private final List<LedgerEntry> entries = new ArrayList<>();

    public InMemoryRepository() {
    }

    public InMemoryRepository(boolean seedSamples) {
        if (seedSamples) {
            seedDefaultStudents();
        }
    }

    /**
     * Populates sample students matching the demo cards in the project specification.
     */
    public void seedDefaultStudents() {
        addStudent(new Student("A1B2C3D4", "1RV23CS001", "Aarav Sharma", "aarav.sharma@example.edu", "CSE"));
        addStudent(new Student("11223344", "1RV23EC014", "Diya Nair", "diya.nair@example.edu", "ECE"));
        addStudent(new Student("DEADBEEF", "1RV23ME022", "Rohan Kulkarni", "rohan.kulkarni@example.edu", "ME"));
    }

    public void addStudent(Student student) {
        if (student != null) {
            students.add(student);
        }
    }

    public List<Student> getStudents() {
        return Collections.unmodifiableList(students);
    }

    public List<LedgerEntry> getEntries() {
        return Collections.unmodifiableList(entries);
    }

    @Override
    public Optional<Student> findStudentByRfid(String uid) {
        String normalized = ProtocolCodec.normalizeUid(uid);
        for (Student student : students) {
            if (student.getRfidUid().equals(normalized)) {
                return Optional.of(student);
            }
        }
        return Optional.empty();
    }

    @Override
    public void reloadStudents() {
        // In-memory store is already up to date.
    }

    @Override
    public Optional<LedgerEntry> findActiveEntryByUsn(String usn, String date) {
        if (usn == null || date == null) {
            return Optional.empty();
        }
        for (int i = entries.size() - 1; i >= 0; i--) {
            LedgerEntry entry = entries.get(i);
            if (entry.getDate().equals(date)
                    && entry.getStudent() != null
                    && entry.getStudent().getUsn().equalsIgnoreCase(usn.trim())
                    && ProtocolCodec.SHEET_IN_LAB.equals(entry.getStatus())) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    @Override
    public int getNextSerialNumber() {
        if (entries.isEmpty()) {
            return 1;
        }
        int maxSlNo = 0;
        for (LedgerEntry entry : entries) {
            if (entry.getSlNo() > maxSlNo) {
                maxSlNo = entry.getSlNo();
            }
        }
        return maxSlNo + 1;
    }

    @Override
    public void insertNewEntry(LedgerEntry entry) {
        if (entry == null) {
            return;
        }
        int assignedRow = entries.size() + 2; // 1-based sheet row, header is row 1
        entry.assignRowIndex(assignedRow);
        entries.add(entry);
    }

    @Override
    public void updateExitTime(LedgerEntry entry) {
        // Entry is mutated in place via markExit; nothing extra required for in-memory list.
    }

    @Override
    public List<LedgerEntry> findAllActiveEntries(String date) {
        List<LedgerEntry> active = new ArrayList<>();
        for (LedgerEntry entry : entries) {
            if (entry.getDate().equals(date) && ProtocolCodec.SHEET_IN_LAB.equals(entry.getStatus())) {
                active.add(entry);
            }
        }
        return active;
    }

    @Override
    public void markAlertSent(LedgerEntry entry) {
        if (entry != null) {
            entry.markAlertSentFlag();
        }
    }
}
