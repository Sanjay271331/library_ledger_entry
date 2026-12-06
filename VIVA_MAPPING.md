# OOP Viva Mapping — RFID Smart Student Ledger

| OOP Concept | Where Used (Class & File) | One-Line Justification |
| :--- | :--- | :--- |
| Abstraction | `Person` ([Person.java](backend-java/src/main/java/com/ledger/Person.java)) | Models common institutional member attributes and declares `abstract String getIdentifier()` without implementation details. |
| Inheritance | `Student extends Person` ([Student.java](backend-java/src/main/java/com/ledger/Student.java)) | Reuses `name`, `email`, and `department` from `Person` while adding `rfidUid` and `usn`. |
| Polymorphism | `Student.getIdentifier()` & `DatabaseRepository` ([Student.java](backend-java/src/main/java/com/ledger/Student.java), [GoogleSheetsRepository.java](backend-java/src/main/java/com/ledger/GoogleSheetsRepository.java), [InMemoryRepository.java](backend-java/src/main/java/com/ledger/InMemoryRepository.java)) | Overrides `getIdentifier()` to return `usn` and allows `LedgerService` to swap Google Sheets and offline in-memory repositories transparently. |
| Encapsulation | All model and service classes (`Person`, `Student`, `LedgerEntry`, `LedgerService`, `ProtocolCodec`) | Keeps all fields `private`, exposing controlled getters and state transitions like `LedgerEntry.markExit(...)` with no public mutable state. |
| Interface-Based Design | `DatabaseRepository`, `TimeProvider`, `MailSender` ([DatabaseRepository.java](backend-java/src/main/java/com/ledger/DatabaseRepository.java), [TimeProvider.java](backend-java/src/main/java/com/ledger/TimeProvider.java), [MailSender.java](backend-java/src/main/java/com/ledger/MailSender.java)) | Decouples core business logic and `ReminderJob` from Google Sheets, system clocks, and SMTP so unit tests run fast and deterministically offline. |
