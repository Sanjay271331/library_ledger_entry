/**
 * Google Apps Script Web App endpoint for standalone ESP32 WiFi operation.
 * Supports:
 *   ?action=sync                                   -> TIME|yyyy-MM-dd|HH:mm:ss + STU|UID|NAME|USN|IN_LAB(0/1)
 *   ?uid=<HEX>                                     -> Live toggle IN/OUT/ERR
 *   ?uid=<HEX>&mode=<IN|OUT>&date=<yyyy-MM-dd>&time=<HH:mm:ss> -> Queued tap replay
 *
 * After editing, deploy via: Deploy -> Manage deployments -> Edit -> New version -> Deploy.
 */

const WEB_TIME_ZONE = "Asia/Kolkata";
const STUDENT_SHEET_NAME = "Student_Master";
const LOG_SHEET_NAME = "Ledger_Log";

function doGet(e) {
  const params = (e && e.parameter) ? e.parameter : {};
  if (String(params.action || "").toLowerCase() === "sync") {
    return ContentService
      .createTextOutput(handleSync())
      .setMimeType(ContentService.MimeType.TEXT);
  }
  return ContentService
    .createTextOutput(handleUidTap(params.uid || "", params.mode || "", params.date || "", params.time || ""))
    .setMimeType(ContentService.MimeType.TEXT);
}

function doPost(e) {
  const params = (e && e.parameter) ? e.parameter : {};
  let uid = params.uid || "";
  let mode = params.mode || "";
  let tapDate = params.date || "";
  let tapTime = params.time || "";

  if (!uid && e && e.postData && e.postData.contents) {
    const raw = String(e.postData.contents).trim();
    if (raw.startsWith("{")) {
      try {
        const obj = JSON.parse(raw);
        uid = obj.uid || "";
        mode = obj.mode || mode;
        tapDate = obj.date || tapDate;
        tapTime = obj.time || tapTime;
      } catch (ignored) {}
    } else if (raw.toUpperCase().startsWith("UID:")) {
      uid = raw.substring(4);
    } else {
      uid = raw;
    }
  }

  return ContentService
    .createTextOutput(handleUidTap(uid, mode, tapDate, tapTime))
    .setMimeType(ContentService.MimeType.TEXT);
}

function handleSync() {
  try {
    const ss = SpreadsheetApp.getActiveSpreadsheet();
    const studentSheet = ss.getSheetByName(STUDENT_SHEET_NAME);
    const ledgerSheet = ss.getSheetByName(LOG_SHEET_NAME);
    if (!studentSheet || !ledgerSheet) {
      return "ERR|Server Error|N/A";
    }

    const nowDateObj = new Date();
    const today = Utilities.formatDate(nowDateObj, WEB_TIME_ZONE, "yyyy-MM-dd");
    const nowTime = Utilities.formatDate(nowDateObj, WEB_TIME_ZONE, "HH:mm:ss");

    const activeUsns = {};
    const logLastRow = ledgerSheet.getLastRow();
    if (logLastRow >= 2) {
      const logRows = ledgerSheet.getRange(2, 1, logLastRow - 1, 9).getValues();
      for (let i = 0; i < logRows.length; i++) {
        const rowDate = formatSheetDate(logRows[i][1]);
        const rowUsn = String(logRows[i][2] || "").trim().toUpperCase();
        const rowStatus = String(logRows[i][7] || "").trim();
        if (rowDate === today && rowUsn && rowStatus === "IN_LAB") {
          activeUsns[rowUsn] = true;
        }
      }
    }

    const lines = ["TIME|" + today + "|" + nowTime];
    const stuLastRow = studentSheet.getLastRow();
    if (stuLastRow >= 2) {
      const stuRows = studentSheet.getRange(2, 1, stuLastRow - 1, 5).getValues();
      for (let i = 0; i < stuRows.length; i++) {
        const uid = normalizeUid(stuRows[i][0]);
        const usn = cleanPipe(stuRows[i][1]);
        const name = cleanPipe(stuRows[i][2]);
        if (uid) {
          const inLabFlag = activeUsns[usn.toUpperCase()] ? "1" : "0";
          lines.push("STU|" + uid + "|" + name + "|" + usn + "|" + inLabFlag);
        }
      }
    }

    return lines.join("\n");
  } catch (err) {
    Logger.log("handleSync error: " + err);
    return "ERR|Server Error|N/A";
  }
}

function handleUidTap(rawUid, rawMode, rawDate, rawTime) {
  const lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);

    const uid = normalizeUid(rawUid);
    if (!uid) {
      return formatWireReply("ERR", "Unknown Card", "N/A");
    }

    const ss = SpreadsheetApp.getActiveSpreadsheet();
    const studentSheet = ss.getSheetByName(STUDENT_SHEET_NAME);
    const ledgerSheet = ss.getSheetByName(LOG_SHEET_NAME);
    if (!studentSheet || !ledgerSheet) {
      return formatWireReply("ERR", "Server Error", "N/A");
    }

    const nowDateObj = new Date();
    const today = String(rawDate || "").trim() || Utilities.formatDate(nowDateObj, WEB_TIME_ZONE, "yyyy-MM-dd");
    const nowTime = String(rawTime || "").trim() || Utilities.formatDate(nowDateObj, WEB_TIME_ZONE, "HH:mm:ss");
    const mode = String(rawMode || "").trim().toUpperCase();

    const student = findStudentByUid(studentSheet, uid);
    if (!student) {
      if (mode === "UNK") {
        appendUnknownCardLog(ledgerSheet, today, nowTime, uid);
      }
      return formatWireReply("ERR", "Unknown Card", "N/A");
    }

    const lastRow = ledgerSheet.getLastRow();
    let lastSlNo = 0;
    let activeRowIndex = -1;

    if (lastRow >= 2) {
      const rows = ledgerSheet.getRange(2, 1, lastRow - 1, 9).getValues();
      for (let i = rows.length - 1; i >= 0; i--) {
        const sl = parseInt(rows[i][0], 10);
        if (!isNaN(sl) && sl > lastSlNo) {
          lastSlNo = sl;
        }
        if (activeRowIndex < 0) {
          const rowDate = formatSheetDate(rows[i][1]);
          const rowUsn = String(rows[i][2] || "").trim();
          const rowStatus = String(rows[i][7] || "").trim();
          if (rowDate === today &&
              rowUsn.toUpperCase() === student.usn.toUpperCase() &&
              rowStatus === "IN_LAB") {
            activeRowIndex = i + 2;
          }
        }
      }
    }

    if (mode === "OUT" || (mode === "" && activeRowIndex > 0)) {
      if (activeRowIndex > 0) {
        const outCell = ledgerSheet.getRange(activeRowIndex, 7);
        outCell.setNumberFormat("@");
        outCell.setValue(nowTime);
        ledgerSheet.getRange(activeRowIndex, 8).setValue("EXITED");
      }
      return formatWireReply("OUT", student.name, student.usn);
    }

    const nextSlNo = lastSlNo + 1;
    const newRowIndex = Math.max(lastRow + 1, 2);
    const rowRange = ledgerSheet.getRange(newRowIndex, 1, 1, 9);
    ledgerSheet.getRange(newRowIndex, 2).setNumberFormat("@");
    ledgerSheet.getRange(newRowIndex, 6).setNumberFormat("@");
    ledgerSheet.getRange(newRowIndex, 7).setNumberFormat("@");
    rowRange.setValues([[
      nextSlNo,
      today,
      student.usn,
      student.name,
      student.email,
      nowTime,
      "",
      "IN_LAB",
      ""
    ]]);

    return formatWireReply("IN", student.name, student.usn);
  } catch (err) {
    Logger.log("handleUidTap error: " + err);
    return formatWireReply("ERR", "Server Error", "N/A");
  } finally {
    try { lock.releaseLock(); } catch (ignored) {}
  }
}

function appendUnknownCardLog(ledgerSheet, today, nowTime, uid) {
  const lastRow = ledgerSheet.getLastRow();
  let lastSlNo = 0;
  if (lastRow >= 2) {
    const slValues = ledgerSheet.getRange(2, 1, lastRow - 1, 1).getValues();
    for (let i = slValues.length - 1; i >= 0; i--) {
      const sl = parseInt(slValues[i][0], 10);
      if (!isNaN(sl) && sl > lastSlNo) {
        lastSlNo = sl;
      }
    }
  }
  const nextSlNo = lastSlNo + 1;
  const newRowIndex = Math.max(lastRow + 1, 2);
  ledgerSheet.getRange(newRowIndex, 2).setNumberFormat("@");
  ledgerSheet.getRange(newRowIndex, 3).setNumberFormat("@");
  ledgerSheet.getRange(newRowIndex, 6).setNumberFormat("@");
  ledgerSheet.getRange(newRowIndex, 1, 1, 9).setValues([[
    nextSlNo,
    today,
    uid,
    "UNKNOWN CARD",
    "",
    nowTime,
    "",
    "UNKNOWN_CARD",
    ""
  ]]);
}

function findStudentByUid(studentSheet, targetUid) {
  const lastRow = studentSheet.getLastRow();
  if (lastRow < 2) return null;
  const rows = studentSheet.getRange(2, 1, lastRow - 1, 5).getValues();
  for (let i = 0; i < rows.length; i++) {
    const uid = normalizeUid(rows[i][0]);
    if (uid && uid === targetUid) {
      return {
        uid: uid,
        usn: String(rows[i][1] || "").trim(),
        name: String(rows[i][2] || "").trim(),
        email: String(rows[i][3] || "").trim(),
        department: String(rows[i][4] || "").trim()
      };
    }
  }
  return null;
}

function normalizeUid(raw) {
  return String(raw || "").trim().replace(/[\s:]+/g, "").toUpperCase();
}

function cleanPipe(val) {
  return String(val || "").replace(/[\r\n|]+/g, " ").replace(/\s+/g, " ").trim();
}

function formatWireReply(status, name, usn) {
  return status + "|" + cleanPipe(name) + "|" + cleanPipe(usn);
}

function formatSheetDate(val) {
  if (val instanceof Date) {
    return Utilities.formatDate(val, WEB_TIME_ZONE, "yyyy-MM-dd");
  }
  return String(val || "").trim();
}
