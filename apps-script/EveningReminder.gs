/**
 * Google Apps Script evening reminder for Digital_Student_Ledger.
 * Use EITHER this Apps Script trigger OR Java ReminderJob, never both.
 */

const TIME_ZONE = "Asia/Kolkata";
const LEDGER_SHEET_NAME = "Ledger_Log";

function sendMissedCheckoutAlerts() {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  const sheet = ss.getSheetByName(LEDGER_SHEET_NAME);
  if (!sheet) {
    Logger.log("Sheet not found: " + LEDGER_SHEET_NAME);
    return;
  }

  const lastRow = sheet.getLastRow();
  if (lastRow < 2) {
    Logger.log("No attendance rows found.");
    return;
  }

  const todayStr = Utilities.formatDate(new Date(), TIME_ZONE, "yyyy-MM-dd");
  const numRows = lastRow - 1;
  const rows = sheet.getRange(2, 1, numRows, 9).getValues();
  const alertSentColumn = [];
  let alertsSentCount = 0;

  for (let i = 0; i < rows.length; i++) {
    const row = rows[i];
    const rowDate = formatCellDate(row[1]);
    const usn = String(row[2] || "").trim();
    const name = String(row[3] || "").trim();
    const email = String(row[4] || "").trim();
    const inTime = formatCellTime(row[5]);
    const outTime = String(row[6] || "").trim();
    const status = String(row[7] || "").trim();
    const alertSent = String(row[8] || "").trim();

    let updatedAlertSent = alertSent;

    const isToday = rowDate === todayStr;
    const isInLab = status === "IN_LAB";
    const missingOut = outTime === "" || outTime === "---";
    const notAlerted = alertSent.toUpperCase() !== "YES";

    if (isToday && isInLab && missingOut && notAlerted) {
      if (MailApp.getRemainingDailyQuota() <= 0) {
        Logger.log("Daily MailApp quota exhausted; stopping further alerts.");
        alertSentColumn.push([updatedAlertSent]);
        for (let j = i + 1; j < rows.length; j++) {
          alertSentColumn.push([String(rows[j][8] || "").trim()]);
        }
        break;
      }

      if (!email) {
        Logger.log("Skipping row " + (i + 2) + " (USN " + usn + "): blank email.");
      } else {
        const subject = "Action Required: Missed RFID Checkout Alert (" + usn + ")";
        const body =
          "Hello " + name + ",\n\n" +
          "Our lab attendance system shows that you checked in today without tapping out:\n" +
          "  USN     : " + usn + "\n" +
          "  Date    : " + rowDate + "\n" +
          "  In Time : " + inTime + "\n\n" +
          "Please tap your RFID card at the exit reader before leaving the lab, " +
          "or notify the lab coordinator if you have already exited.\n\n" +
          "Regards,\n" +
          "RFID Smart Student Ledger";

        MailApp.sendEmail(email, subject, body);
        updatedAlertSent = "YES";
        alertsSentCount++;
      }
    }

    alertSentColumn.push([updatedAlertSent]);
  }

  sheet.getRange(2, 9, alertSentColumn.length, 1).setValues(alertSentColumn);
  Logger.log("Evening reminder complete for " + todayStr + ". Alerts sent: " + alertsSentCount);
}

function setupDailyTrigger() {
  const triggers = ScriptApp.getProjectTriggers();
  for (let i = 0; i < triggers.length; i++) {
    if (triggers[i].getHandlerFunction() === "sendMissedCheckoutAlerts") {
      ScriptApp.deleteTrigger(triggers[i]);
    }
  }

  ScriptApp.newTrigger("sendMissedCheckoutAlerts")
    .timeBased()
    .everyDays(1)
    .atHour(18)
    .inTimezone(TIME_ZONE)
    .create();

  Logger.log("Created daily 18:00 IST trigger for sendMissedCheckoutAlerts.");
}

function formatCellDate(val) {
  if (val instanceof Date) {
    return Utilities.formatDate(val, TIME_ZONE, "yyyy-MM-dd");
  }
  return String(val || "").trim();
}

function formatCellTime(val) {
  if (val instanceof Date) {
    return Utilities.formatDate(val, TIME_ZONE, "HH:mm:ss");
  }
  return String(val || "").trim();
}
