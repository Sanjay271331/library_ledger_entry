package com.ledger;

import java.util.List;

/**
 * Fallback Java evening reminder job that emails students who tapped IN today without checking OUT.
 * Use EITHER Apps Script ({@code EveningReminder.gs}) OR this job, never both.
 */
public class ReminderJob implements Runnable {
    private final DatabaseRepository repository;
    private final TimeProvider timeProvider;
    private final MailSender mailSender;

    public ReminderJob(DatabaseRepository repository, TimeProvider timeProvider, MailSender mailSender) {
        if (repository == null || timeProvider == null || mailSender == null) {
            throw new IllegalArgumentException("Repository, TimeProvider, and MailSender must not be null");
        }
        this.repository = repository;
        this.timeProvider = timeProvider;
        this.mailSender = mailSender;
    }

    public static void main(String[] args) throws Exception {
        String credsPath = args.length >= 1 && !args[0].isBlank()
                ? args[0].trim()
                : SheetsClientFactory.DEFAULT_CREDENTIALS_PATH;
        String spreadsheetId = args.length >= 2 && !args[1].isBlank()
                ? args[1].trim()
                : System.getenv("SPREADSHEET_ID");

        DatabaseRepository repository = new GoogleSheetsRepository(SheetsClientFactory.create(credsPath), spreadsheetId);
        TimeProvider timeProvider = new SystemTimeProvider();
        MailSender mailSender = new JakartaMailSender();

        new ReminderJob(repository, timeProvider, mailSender).run();
    }

    @Override
    public void run() {
        String today = timeProvider.today();
        List<LedgerEntry> activeEntries = repository.findAllActiveEntries(today);
        int sentCount = 0;

        for (LedgerEntry entry : activeEntries) {
            if (!isEligibleForAlert(entry, today)) {
                continue;
            }
            Student student = entry.getStudent();
            String email = student == null ? "" : safeTrim(student.getEmail());
            if (email.isEmpty()) {
                System.err.println("Skipping alert for USN "
                        + (student == null ? "UNKNOWN" : student.getUsn())
                        + ": blank email address.");
                continue;
            }

            String usn = safeTrim(student.getUsn());
            String name = safeTrim(student.getName());
            String subject = "Action Required: Missed RFID Checkout Alert (" + usn + ")";
            String body = buildEmailBody(name, usn, entry.getDate(), entry.getInTime());

            try {
                mailSender.send(email, subject, body);
                entry.markAlertSentFlag();
                repository.markAlertSent(entry);
                sentCount++;
            } catch (Exception e) {
                System.err.println("Failed to send alert to " + email + " (USN " + usn + "): " + e.getMessage());
            }
        }
        System.out.println("ReminderJob finished for " + today + ". Alerts sent: " + sentCount);
    }

    private static boolean isEligibleForAlert(LedgerEntry entry, String today) {
        if (entry == null || !today.equals(entry.getDate())) {
            return false;
        }
        if (!ProtocolCodec.SHEET_IN_LAB.equals(entry.getStatus())) {
            return false;
        }
        String outTime = safeTrim(entry.getOutTime());
        if (!outTime.isEmpty() && !"---".equals(outTime)) {
            return false;
        }
        return !"YES".equalsIgnoreCase(safeTrim(entry.getAlertSent()));
    }

    private static String buildEmailBody(String name, String usn, String date, String inTime) {
        return "Hello " + name + ",\n\n"
                + "Our lab attendance system shows that you checked in today without tapping out:\n"
                + "  USN     : " + usn + "\n"
                + "  Date    : " + date + "\n"
                + "  In Time : " + inTime + "\n\n"
                + "Please tap your RFID card at the exit reader before leaving the lab, "
                + "or notify the lab coordinator if you have already exited.\n\n"
                + "Regards,\n"
                + "RFID Smart Student Ledger";
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }
}
