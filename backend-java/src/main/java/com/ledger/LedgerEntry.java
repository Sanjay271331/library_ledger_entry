package com.ledger;

import java.util.List;

/**
 * Represents a single attendance row in the {@code Ledger_Log} sheet.
 */
public class LedgerEntry {
    private int rowIndex;
    private final int slNo;
    private final String date;
    private final Student student;
    private final String inTime;
    private String outTime;
    private String status;
    private String alertSent;

    public LedgerEntry(int rowIndex,
                       int slNo,
                       String date,
                       Student student,
                       String inTime,
                       String outTime,
                       String status,
                       String alertSent) {
        this.rowIndex = rowIndex;
        this.slNo = slNo;
        this.date = safeString(date);
        this.student = student;
        this.inTime = safeString(inTime);
        this.outTime = safeString(outTime);
        this.status = safeString(status);
        this.alertSent = safeString(alertSent);
    }

    public int getRowIndex() {
        return rowIndex;
    }

    public int getSlNo() {
        return slNo;
    }

    public String getDate() {
        return date;
    }

    public Student getStudent() {
        return student;
    }

    public String getInTime() {
        return inTime;
    }

    public String getOutTime() {
        return outTime;
    }

    public String getStatus() {
        return status;
    }

    public String getAlertSent() {
        return alertSent;
    }

    /**
     * Marks this ledger entry as exited at the given time.
     */
    public void markExit(String exitTime) {
        this.outTime = safeString(exitTime);
        this.status = ProtocolCodec.SHEET_EXITED;
    }

    /**
     * Records that a missed-checkout alert has been sent for this entry.
     */
    public void markAlertSentFlag() {
        this.alertSent = "YES";
    }

    void assignRowIndex(int rowIndex) {
        this.rowIndex = rowIndex;
    }

    /**
     * Returns columns A..I in exact {@code Ledger_Log} order:
     * {@code Sl_No, Date, USN, Student_Name, Student_Email, In_Time, Out_Time, Status, Alert_Sent}.
     */
    public List<Object> toSheetRow() {
        String usn = student == null ? "" : safeString(student.getUsn());
        String name = student == null ? "" : safeString(student.getName());
        String email = student == null ? "" : safeString(student.getEmail());
        return List.of(
                slNo,
                safeString(date),
                usn,
                name,
                email,
                safeString(inTime),
                safeString(outTime),
                safeString(status),
                safeString(alertSent)
        );
    }

    private static String safeString(String value) {
        return value == null ? "" : value;
    }
}
