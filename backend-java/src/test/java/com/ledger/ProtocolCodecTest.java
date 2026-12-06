package com.ledger;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolCodecTest {

    @Test
    void lowercaseAndSpacedUidsAreNormalized() {
        Optional<String> parsed = ProtocolCodec.parseUidLine("  UID: a1 b2:c3 d4  ");
        assertTrue(parsed.isPresent());
        assertEquals("A1B2C3D4", parsed.get());
    }

    @Test
    void linesWithoutUidPrefixAreRejected() {
        assertTrue(ProtocolCodec.parseUidLine(null).isEmpty());
        assertTrue(ProtocolCodec.parseUidLine("").isEmpty());
        assertTrue(ProtocolCodec.parseUidLine("A1B2C3D4").isEmpty());
        assertTrue(ProtocolCodec.parseUidLine("READY").isEmpty());
        assertTrue(ProtocolCodec.parseUidLine("UID:   ").isEmpty());
    }

    @Test
    void namesWithPipeOrNewlinesAreSanitizedAndReplyAlwaysHasThreeParts() {
        String reply = ProtocolCodec.formatReply(
                ProtocolCodec.WIRE_IN,
                "Aarav|Sharma\nJr\r",
                "1RV23|CS001\n"
        );
        String[] parts = reply.split("\\|", -1);
        assertEquals(3, parts.length);
        assertEquals("IN", parts[0]);
        assertEquals("Aarav Sharma Jr", parts[1]);
        assertEquals("1RV23 CS001", parts[2]);
    }

    @Test
    void invalidWireStatusDefaultsToErrWithThreeParts() {
        String reply = ProtocolCodec.formatReply("UNKNOWN", null, null);
        String[] parts = reply.split("\\|", -1);
        assertEquals(3, parts.length);
        assertEquals("ERR||", reply);
    }
}
