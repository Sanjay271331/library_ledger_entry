package com.ledger;

import com.fazecast.jSerialComm.SerialPort;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Optional;

/**
 * Main serial bridge connecting the ESP32 RFID reader to the {@link LedgerService}.
 * Usage: {@code SerialBridgeRunner [--memory] [--creds=<path>] [--sheet=<spreadsheetId>] [COM_PORT]}
 */
public class SerialBridgeRunner {
    private static final int BAUD_RATE = 9600;
    private static final long RETRY_DELAY_MS = 3000L;
    private static final String[] USB_PORT_HINTS = {
            "USB", "CH340", "CP210", "FTDI", "ESP", "ARDUINO", "UART", "TTYUSB", "TTYACM", "COM"
    };

    public static void main(String[] args) {
        boolean useMemory = false;
        String requestedPort = null;
        String credsPath = SheetsClientFactory.DEFAULT_CREDENTIALS_PATH;
        String sheetId = System.getenv("SPREADSHEET_ID");

        for (String arg : args) {
            if ("--memory".equalsIgnoreCase(arg)) {
                useMemory = true;
            } else if (arg.startsWith("--creds=")) {
                credsPath = arg.substring("--creds=".length());
            } else if (arg.startsWith("--sheet=")) {
                sheetId = arg.substring("--sheet=".length());
            } else if (!arg.startsWith("--") && requestedPort == null) {
                requestedPort = arg;
            }
        }

        TimeProvider timeProvider = new SystemTimeProvider();
        DatabaseRepository repository;
        try {
            if (useMemory) {
                log(timeProvider, "Starting SerialBridgeRunner in --memory mode (offline sample students)");
                repository = new InMemoryRepository(true);
            } else {
                log(timeProvider, "Starting SerialBridgeRunner with Google Sheets repository");
                repository = new GoogleSheetsRepository(SheetsClientFactory.create(credsPath), sheetId);
            }
        } catch (Exception e) {
            log(timeProvider, "Fatal initialization error: " + e.getMessage());
            e.printStackTrace(System.err);
            System.exit(1);
            return;
        }

        LedgerService ledgerService = new LedgerService(repository, timeProvider);
        configureWindowsNativeLibrary();
        runBridgeLoop(requestedPort, ledgerService, timeProvider);
    }

    /**
     * Pre-extracts the architecture-matched Windows jSerialComm DLL so jSerialComm 2.10.4
     * does not fail trying aarch64 before x86_64 on Windows x64 JVMs.
     */
    private static void configureWindowsNativeLibrary() {
        String existingPath = System.getProperty("jSerialComm.library.path");
        if (existingPath != null && !existingPath.isBlank()) {
            return;
        }
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!osName.contains("win")) {
            return;
        }
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String archFolder;
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            archFolder = "aarch64";
        } else if (arch.contains("64")) {
            archFolder = "x86_64";
        } else if (arch.contains("86")) {
            archFolder = "x86";
        } else {
            return;
        }

        String resourcePath = "/Windows/" + archFolder + "/jSerialComm.dll";
        try (InputStream in = SerialBridgeRunner.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return;
            }
            Path tempDir = Files.createTempDirectory("jserialcomm-native");
            tempDir.toFile().deleteOnExit();
            Path dllPath = tempDir.resolve("jSerialComm.dll");
            dllPath.toFile().deleteOnExit();
            Files.copy(in, dllPath, StandardCopyOption.REPLACE_EXISTING);
            System.setProperty("jSerialComm.library.path", tempDir.toAbsolutePath().toString());
        } catch (IOException ignored) {
            // Fall back to jSerialComm's default loader if extraction fails.
        }
    }

    private static void runBridgeLoop(String requestedPort, LedgerService ledgerService, TimeProvider timeProvider) {
        while (!Thread.currentThread().isInterrupted()) {
            SerialPort port = selectSerialPort(requestedPort, timeProvider);
            if (port == null) {
                log(timeProvider, "No matching serial port found. Retrying in 3 seconds...");
                sleepQuietly(RETRY_DELAY_MS);
                continue;
            }

            port.setComPortParameters(BAUD_RATE, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
            port.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 500, 0);

            if (!port.openPort()) {
                log(timeProvider, "Failed to open port " + port.getSystemPortName() + ". Retrying in 3 seconds...");
                sleepQuietly(RETRY_DELAY_MS);
                continue;
            }

            log(timeProvider, "Connected to " + port.getSystemPortName()
                    + " (" + port.getDescriptivePortName() + ") at " + BAUD_RATE + " baud");
            try {
                pumpSerialLines(port, ledgerService, timeProvider);
            } catch (Exception e) {
                log(timeProvider, "Serial connection error on " + port.getSystemPortName() + ": " + e.getMessage());
            } finally {
                if (port.isOpen()) {
                    port.closePort();
                }
                log(timeProvider, "Disconnected from " + port.getSystemPortName() + ". Retrying in 3 seconds...");
            }
            sleepQuietly(RETRY_DELAY_MS);
        }
    }

    private static void pumpSerialLines(SerialPort port, LedgerService ledgerService, TimeProvider timeProvider) {
        byte[] buffer = new byte[256];
        StringBuilder lineBuffer = new StringBuilder();

        while (port.isOpen() && !Thread.currentThread().isInterrupted()) {
            int bytesRead = port.readBytes(buffer, buffer.length);
            if (bytesRead < 0) {
                break;
            }
            if (bytesRead == 0) {
                continue;
            }

            String chunk = new String(buffer, 0, bytesRead, StandardCharsets.UTF_8);
            for (int i = 0; i < chunk.length(); i++) {
                char ch = chunk.charAt(i);
                if (ch == '\n') {
                    String line = lineBuffer.toString().replace("\r", "").trim();
                    lineBuffer.setLength(0);
                    if (!line.isEmpty() && !handleLine(port, line, ledgerService, timeProvider)) {
                        return;
                    }
                } else {
                    lineBuffer.append(ch);
                }
            }
        }
    }

    private static boolean handleLine(SerialPort port,
                                      String line,
                                      LedgerService ledgerService,
                                      TimeProvider timeProvider) {
        Optional<String> uidOpt = ProtocolCodec.parseUidLine(line);
        if (uidOpt.isEmpty()) {
            log(timeProvider, "Ignored serial line: " + line);
            return true;
        }

        String uid = uidOpt.get();
        String reply = ledgerService.process(uid);
        log(timeProvider, "UID=" + uid + " -> " + reply);

        byte[] payload = (reply + "\n").getBytes(StandardCharsets.UTF_8);
        int written = port.writeBytes(payload, payload.length);
        if (written < payload.length) {
            log(timeProvider, "Failed to write complete reply to serial port");
            return false;
        }
        return true;
    }

    private static SerialPort selectSerialPort(String requestedPort, TimeProvider timeProvider) {
        SerialPort[] ports = SerialPort.getCommPorts();
        if (ports.length == 0) {
            return null;
        }

        StringBuilder available = new StringBuilder("Available serial ports: ");
        for (int i = 0; i < ports.length; i++) {
            if (i > 0) {
                available.append(", ");
            }
            available.append(ports[i].getSystemPortName())
                    .append(" [")
                    .append(ports[i].getDescriptivePortName())
                    .append("]");
        }
        log(timeProvider, available.toString());

        if (requestedPort != null && !requestedPort.isBlank()) {
            String target = requestedPort.trim();
            for (SerialPort port : ports) {
                if (port.getSystemPortName().equalsIgnoreCase(target)) {
                    return port;
                }
            }
            log(timeProvider, "Requested port '" + target + "' was not found among available ports.");
            return null;
        }

        for (SerialPort port : ports) {
            String combined = (port.getSystemPortName() + " "
                    + port.getDescriptivePortName() + " "
                    + port.getPortDescription()).toUpperCase(Locale.ROOT);
            for (String hint : USB_PORT_HINTS) {
                if (combined.contains(hint)) {
                    return port;
                }
            }
        }
        return ports[0];
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void log(TimeProvider timeProvider, String message) {
        System.out.println("[" + timeProvider.today() + " " + timeProvider.now() + "] " + message);
    }
}
