package com.ledger;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Single source of truth for the serial wire protocol and its status mapping to sheet statuses.
 */
public final class ProtocolCodec {
    public static final String WIRE_IN = "IN";
    public static final String WIRE_OUT = "OUT";
    public static final String WIRE_ERR = "ERR";

    public static final String SHEET_IN_LAB = "IN_LAB";
    public static final String SHEET_EXITED = "EXITED";

    private static final String UID_PREFIX = "UID:";
    private static final Set<String> VALID_WIRE_STATUSES = Set.of(WIRE_IN, WIRE_OUT, WIRE_ERR);
    private static final Map<String, String> SHEET_TO_WIRE = Map.of(
            SHEET_IN_LAB, WIRE_IN,
            SHEET_EXITED, WIRE_OUT
    );
    private static final Map<String, String> WIRE_TO_SHEET = Map.of(
            WIRE_IN, SHEET_IN_LAB,
            WIRE_OUT, SHEET_EXITED
    );

    private ProtocolCodec() {
    }

    /**
     * Normalizes an RFID UID by removing whitespace and colons and uppercasing.
     */
    public static String normalizeUid(String rawUid) {
        if (rawUid == null) {
            return "";
        }
        return rawUid.trim()
                .replaceAll("[\\s:]+", "")
                .toUpperCase(Locale.ROOT);
    }

    /**
     * Parses an incoming serial line of the form {@code UID:<HEX>}.
     * Returns empty if the line does not start with {@code UID:} or has an empty UID.
     */
    public static Optional<String> parseUidLine(String line) {
        if (line == null) {
            return Optional.empty();
        }
        String trimmed = line.trim();
        if (!trimmed.startsWith(UID_PREFIX)) {
            return Optional.empty();
        }
        String normalized = normalizeUid(trimmed.substring(UID_PREFIX.length()));
        if (normalized.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(normalized);
    }

    /**
     * Formats an outgoing ESP32-to-PC UID line.
     */
    public static String formatUidLine(String uid) {
        return UID_PREFIX + normalizeUid(uid);
    }

    /**
     * Maps a sheet status ({@code IN_LAB}, {@code EXITED}) to a serial wire status.
     */
    public static String toWireStatus(String sheetStatus) {
        if (sheetStatus == null) {
            return WIRE_ERR;
        }
        return SHEET_TO_WIRE.getOrDefault(sheetStatus.trim(), WIRE_ERR);
    }

    /**
     * Maps a serial wire status ({@code IN}, {@code OUT}) to a sheet status if applicable.
     */
    public static Optional<String> toSheetStatus(String wireStatus) {
        if (wireStatus == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(WIRE_TO_SHEET.get(wireStatus.trim()));
    }

    /**
     * Formats a PC-to-ESP32 reply as {@code <STATUS>|<NAME>|<USN>} with delimiters stripped.
     */
    public static String formatReply(String wireStatus, String name, String usn) {
        String validStatus = (wireStatus != null && VALID_WIRE_STATUSES.contains(wireStatus))
                ? wireStatus
                : WIRE_ERR;
        return validStatus + "|" + sanitizeField(name) + "|" + sanitizeField(usn);
    }

    /**
     * Formats a reply using a sheet status mapped to its corresponding wire status.
     */
    public static String formatReplyForSheetStatus(String sheetStatus, String name, String usn) {
        return formatReply(toWireStatus(sheetStatus), name, usn);
    }

    private static String sanitizeField(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("[\\r\\n|]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
