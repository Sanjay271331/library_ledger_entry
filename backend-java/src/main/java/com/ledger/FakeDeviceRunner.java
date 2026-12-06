package com.ledger;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

/**
 * Simulates an ESP32 RFID terminal over stdin or a UID file using an offline {@link InMemoryRepository}.
 */
public class FakeDeviceRunner {
    public static void main(String[] args) throws IOException {
        InMemoryRepository repository = new InMemoryRepository(true);
        TimeProvider timeProvider = new SystemTimeProvider();
        LedgerService ledgerService = new LedgerService(repository, timeProvider);

        if (args.length > 0 && !args[0].isBlank()) {
            Path inputFile = Paths.get(args[0].trim());
            try (BufferedReader reader = Files.newBufferedReader(inputFile, StandardCharsets.UTF_8)) {
                runLoop(reader, ledgerService, false);
            }
        } else {
            System.out.println("FakeDeviceRunner (offline ESP32 simulator). Sample UIDs: A1B2C3D4, 11223344, DEADBEEF");
            System.out.println("Enter a UID (or 'UID:<HEX>'), or type 'exit'/'quit' to stop:");
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                runLoop(reader, ledgerService, true);
            }
        }
    }

    private static void runLoop(BufferedReader reader, LedgerService ledgerService, boolean interactive)
            throws IOException {
        while (true) {
            if (interactive) {
                System.out.print("> ");
                System.out.flush();
            }
            String rawLine = reader.readLine();
            if (rawLine == null) {
                break;
            }
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if ("exit".equalsIgnoreCase(trimmed) || "quit".equalsIgnoreCase(trimmed)) {
                break;
            }

            String wireLine = trimmed.startsWith("UID:")
                    ? trimmed
                    : ProtocolCodec.formatUidLine(trimmed);

            System.out.println("Serial TX: " + wireLine);
            Optional<String> parsedUid = ProtocolCodec.parseUidLine(wireLine);
            if (parsedUid.isEmpty()) {
                System.out.println("Ignored invalid line (empty UID).");
                continue;
            }

            String reply = ledgerService.process(parsedUid.get());
            System.out.println("Serial RX: " + reply);
            printSimulatedLcd(reply);
        }
    }

    private static void printSimulatedLcd(String reply) {
        String[] parts = reply.split("\\|", -1);
        String status = parts.length > 0 ? parts[0] : ProtocolCodec.WIRE_ERR;
        String name = parts.length > 1 ? parts[1] : "";
        String usn = parts.length > 2 ? parts[2] : "";

        String headline;
        if (ProtocolCodec.WIRE_IN.equals(status)) {
            headline = "Welcome";
        } else if (ProtocolCodec.WIRE_OUT.equals(status)) {
            headline = "Goodbye";
        } else {
            headline = "Access Denied";
        }

        System.out.println("LCD [16x2]: " + headline + " | " + name + " | " + usn);
    }
}
