package com.ledger;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LedgerServiceTest {

    @Test
    void unknownCardReturnsErrorReply() {
        InMemoryRepository repo = new InMemoryRepository(true);
        FixedTimeProvider clock = new FixedTimeProvider("2026-12-06", "09:15:00");
        LedgerService service = new LedgerService(repo, clock);

        String reply = service.process("99887766");
        assertEquals("ERR|Unknown Card|N/A", reply);
        assertEquals(0, repo.getEntries().size());
    }

    @Test
    void firstSecondAndThirdTapsOnSameDayFollowInOutInLifecycle() {
        InMemoryRepository repo = new InMemoryRepository(true);
        FixedTimeProvider clock = new FixedTimeProvider("2026-12-06", "09:00:00");
        LedgerService service = new LedgerService(repo, clock);

        // 1st tap -> IN
        String tap1 = service.process("A1B2C3D4");
        assertEquals("IN|Aarav Sharma|1RV23CS001", tap1);
        assertEquals(1, repo.getEntries().size());
        LedgerEntry firstEntry = repo.getEntries().get(0);
        assertEquals(1, firstEntry.getSlNo());
        assertEquals("IN_LAB", firstEntry.getStatus());
        assertEquals("09:00:00", firstEntry.getInTime());
        assertEquals("", firstEntry.getOutTime());

        // 2nd tap -> OUT
        clock.setTime("12:30:00");
        String tap2 = service.process("a1 b2:c3 d4");
        assertEquals("OUT|Aarav Sharma|1RV23CS001", tap2);
        assertEquals(1, repo.getEntries().size());
        assertEquals("EXITED", firstEntry.getStatus());
        assertEquals("12:30:00", firstEntry.getOutTime());

        // 3rd tap same day -> IN with new row and incremented Sl_No
        clock.setTime("14:05:00");
        String tap3 = service.process("A1B2C3D4");
        assertEquals("IN|Aarav Sharma|1RV23CS001", tap3);
        assertEquals(2, repo.getEntries().size());
        LedgerEntry secondEntry = repo.getEntries().get(1);
        assertEquals(2, secondEntry.getSlNo());
        assertEquals("IN_LAB", secondEntry.getStatus());
        assertEquals("14:05:00", secondEntry.getInTime());
    }

    @Test
    void repositoryExceptionReturnsServerErrorReply() {
        DatabaseRepository failingRepo = new DatabaseRepository() {
            @Override
            public Optional<Student> findStudentByRfid(String uid) {
                throw new RuntimeException("Simulated Sheets outage");
            }

            @Override
            public void reloadStudents() {
            }

            @Override
            public Optional<LedgerEntry> findActiveEntryByUsn(String usn, String date) {
                return Optional.empty();
            }

            @Override
            public int getNextSerialNumber() {
                return 1;
            }

            @Override
            public void insertNewEntry(LedgerEntry entry) {
            }

            @Override
            public void updateExitTime(LedgerEntry entry) {
            }

            @Override
            public List<LedgerEntry> findAllActiveEntries(String date) {
                return Collections.emptyList();
            }

            @Override
            public void markAlertSent(LedgerEntry entry) {
            }
        };

        LedgerService service = new LedgerService(failingRepo, new FixedTimeProvider("2026-12-06", "10:00:00"));
        assertEquals("ERR|Server Error|N/A", service.process("A1B2C3D4"));
    }
}
