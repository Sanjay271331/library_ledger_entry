package com.ledger;

import java.util.Optional;

/**
 * Core attendance state machine: maps an RFID tap to entry ({@code IN}), exit ({@code OUT}), or error ({@code ERR}).
 */
public class LedgerService {
    private final DatabaseRepository repository;
    private final TimeProvider timeProvider;

    public LedgerService(DatabaseRepository repository, TimeProvider timeProvider) {
        if (repository == null) {
            throw new IllegalArgumentException("DatabaseRepository must not be null");
        }
        if (timeProvider == null) {
            throw new IllegalArgumentException("TimeProvider must not be null");
        }
        this.repository = repository;
        this.timeProvider = timeProvider;
    }

    /**
     * Processes a raw RFID UID and returns a formatted wire reply {@code <STATUS>|<NAME>|<USN>}.
     */
    public String process(String rawUid) {
        try {
            String uid = ProtocolCodec.normalizeUid(rawUid);
            if (uid.isEmpty()) {
                return ProtocolCodec.formatReply(ProtocolCodec.WIRE_ERR, "Unknown Card", "N/A");
            }

            Optional<Student> studentOpt = repository.findStudentByRfid(uid);
            if (studentOpt.isEmpty()) {
                repository.reloadStudents();
                studentOpt = repository.findStudentByRfid(uid);
            }
            if (studentOpt.isEmpty()) {
                return ProtocolCodec.formatReply(ProtocolCodec.WIRE_ERR, "Unknown Card", "N/A");
            }

            Student student = studentOpt.get();
            String today = timeProvider.today();
            String now = timeProvider.now();

            Optional<LedgerEntry> activeEntryOpt = repository.findActiveEntryByUsn(student.getUsn(), today);
            if (activeEntryOpt.isPresent()) {
                LedgerEntry activeEntry = activeEntryOpt.get();
                activeEntry.markExit(now);
                repository.updateExitTime(activeEntry);
                return ProtocolCodec.formatReplyForSheetStatus(
                        activeEntry.getStatus(),
                        student.getName(),
                        student.getUsn()
                );
            }

            int nextSlNo = repository.getNextSerialNumber();
            LedgerEntry newEntry = new LedgerEntry(
                    0,
                    nextSlNo,
                    today,
                    student,
                    now,
                    "",
                    ProtocolCodec.SHEET_IN_LAB,
                    ""
            );
            repository.insertNewEntry(newEntry);
            return ProtocolCodec.formatReplyForSheetStatus(
                    newEntry.getStatus(),
                    student.getName(),
                    student.getUsn()
            );
        } catch (Exception e) {
            System.err.println("[" + safeNow() + "] Error processing UID '" + rawUid + "': " + e.getMessage());
            e.printStackTrace(System.err);
            return ProtocolCodec.formatReply(ProtocolCodec.WIRE_ERR, "Server Error", "N/A");
        }
    }

    private String safeNow() {
        try {
            return timeProvider.today() + " " + timeProvider.now();
        } catch (Exception ignored) {
            return "unknown-time";
        }
    }
}
