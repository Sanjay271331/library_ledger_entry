package com.ledger;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReminderJobTest {

    private static class FakeMailSender implements MailSender {
        record SentMail(String to, String subject, String body) {}
        final List<SentMail> sent = new ArrayList<>();

        @Override
        public void send(String to, String subject, String body) {
            sent.add(new SentMail(to, subject, body));
        }
    }

    @Test
    void emailsOnlyEligibleActiveEntriesFromTodayAndMarksAlertSent() {
        InMemoryRepository repo = new InMemoryRepository(false);
        Student s1 = new Student("AA11", "1RV23CS001", "Aarav", "aarav@example.edu", "CSE");
        Student s2 = new Student("BB22", "1RV23CS002", "Diya", "diya@example.edu", "CSE");
        Student s3 = new Student("CC33", "1RV23CS003", "Rohan", "   ", "ME");
        Student s4 = new Student("DD44", "1RV23CS004", "Meera", "meera@example.edu", "ECE");
        Student s5 = new Student("EE55", "1RV23CS005", "Kabir", "kabir@example.edu", "ISE");
        Student s6 = new Student("FF66", "1RV23CS006", "Neha", "neha@example.edu", "CSE");

        String today = "2026-12-06";
        String yesterday = "2026-12-05";

        // Eligible: today + IN_LAB + empty Out_Time + Alert_Sent != YES
        LedgerEntry eligibleEmptyOut = new LedgerEntry(2, 1, today, s1, "09:00:00", "", "IN_LAB", "");
        // Eligible: today + IN_LAB + "---" Out_Time + Alert_Sent != YES
        LedgerEntry eligibleDashOut = new LedgerEntry(3, 2, today, s2, "09:30:00", "---", "IN_LAB", "");
        // Skip: blank email
        LedgerEntry blankEmail = new LedgerEntry(4, 3, today, s3, "10:00:00", "", "IN_LAB", "");
        // Skip: already alerted
        LedgerEntry alreadyAlerted = new LedgerEntry(5, 4, today, s4, "10:15:00", "", "IN_LAB", "YES");
        // Skip: already exited
        LedgerEntry exited = new LedgerEntry(6, 5, today, s5, "08:30:00", "13:00:00", "EXITED", "");
        // Skip: previous day
        LedgerEntry oldDate = new LedgerEntry(7, 6, yesterday, s6, "11:00:00", "", "IN_LAB", "");

        repo.insertNewEntry(eligibleEmptyOut);
        repo.insertNewEntry(eligibleDashOut);
        repo.insertNewEntry(blankEmail);
        repo.insertNewEntry(alreadyAlerted);
        repo.insertNewEntry(exited);
        repo.insertNewEntry(oldDate);

        FakeMailSender mailSender = new FakeMailSender();
        ReminderJob job = new ReminderJob(repo, new FixedTimeProvider(today, "18:00:00"), mailSender);
        job.run();

        assertEquals(2, mailSender.sent.size());
        assertEquals("aarav@example.edu", mailSender.sent.get(0).to());
        assertEquals("Action Required: Missed RFID Checkout Alert (1RV23CS001)", mailSender.sent.get(0).subject());
        assertTrue(mailSender.sent.get(0).body().contains("Aarav"));
        assertTrue(mailSender.sent.get(0).body().contains("09:00:00"));

        assertEquals("diya@example.edu", mailSender.sent.get(1).to());
        assertEquals("Action Required: Missed RFID Checkout Alert (1RV23CS002)", mailSender.sent.get(1).subject());

        assertEquals("YES", eligibleEmptyOut.getAlertSent());
        assertEquals("YES", eligibleDashOut.getAlertSent());
        assertEquals("", blankEmail.getAlertSent());
        assertEquals("YES", alreadyAlerted.getAlertSent());
        assertEquals("", exited.getAlertSent());
        assertEquals("", oldDate.getAlertSent());
    }
}
