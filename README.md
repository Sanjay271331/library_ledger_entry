# RFID Smart Student Ledger

## 1. Hardware & Arduino Setup
- Install Arduino IDE libraries: **MFRC522** (by miguelbalboa) and **LiquidCrystal I2C** (by Frank de Brabander).
- Flash `firmware/rfid_ledger/rfid_ledger.ino` to the ESP32 DevKit V1 (9600 baud).

## 2. Google Sheets & Service Account Setup
1. Create a Google Sheet named `Digital_Student_Ledger` and copy its Spreadsheet ID.
2. Create a Google Cloud Service Account key (`credentials.json`) in `backend-java/`.
3. **Share `Digital_Student_Ledger` with the service account `client_email` as Editor.**
4. Format `Ledger_Log` columns **B** (`Date`), **F** (`In_Time`), **G** (`Out_Time`) and `Student_Master` columns **A**, **B** as **Plain Text** (`SetupTool` automates this).

## 3. Build & Run Java Middleware (from `backend-java/`)
```bash
mvn test
mvn package
```
- **Initialize Sheet tabs & headers** (add `--samples` for 3 sample students):
  `mvn exec:java -Dexec.mainClass=com.ledger.SetupTool -Dexec.args="credentials.json <SPREADSHEET_ID> --samples"`
- **Run Serial Bridge (Google Sheets mode)**:
  `set SPREADSHEET_ID=<SPREADSHEET_ID>` then `mvn exec:java -Dexec.mainClass=com.ledger.SerialBridgeRunner` (or `java -jar target/rfid-smart-ledger-1.0.0.jar [COM_PORT]`)
- **Run Serial Bridge (Offline `--memory` mode)**:
  `mvn exec:java -Dexec.mainClass=com.ledger.SerialBridgeRunner -Dexec.args="--memory [COM_PORT]"`
- **Run Offline ESP32 Simulator (`FakeDeviceRunner`)**:
  `mvn exec:java -Dexec.mainClass=com.ledger.FakeDeviceRunner`

## 4. Evening Missed-Checkout Alerts (Use ONE Only)
> **Important:** Use **either** Google Apps Script **or** Java `ReminderJob` — **never both** (prevents duplicate emails).
- **Option A (Apps Script):** Open *Extensions -> Apps Script* in `Digital_Student_Ledger`, paste `apps-script/EveningReminder.gs` and `apps-script/appsscript.json`, then run `setupDailyTrigger()` once (18:00 IST).
- **Option B (Java `ReminderJob`):** Set `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASS`, `SPREADSHEET_ID`, and run:
  `mvn exec:java -Dexec.mainClass=com.ledger.ReminderJob -Dexec.args="credentials.json <SPREADSHEET_ID>"`
