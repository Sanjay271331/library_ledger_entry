package com.ledger;

/**
 * Represents a student registered in {@code Student_Master} with an RFID card UID and USN.
 */
public class Student extends Person {
    private final String rfidUid;
    private final String usn;

    public Student(String rfidUid, String usn, String name, String email, String department) {
        super(name, email, department);
        this.rfidUid = ProtocolCodec.normalizeUid(rfidUid);
        this.usn = usn == null ? "" : usn.trim();
    }

    public String getRfidUid() {
        return rfidUid;
    }

    public String getUsn() {
        return usn;
    }

    @Override
    public String getIdentifier() {
        return usn;
    }
}
