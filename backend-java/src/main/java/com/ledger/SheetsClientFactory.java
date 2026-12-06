package com.ledger;

import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.SheetsScopes;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.GoogleCredentials;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.util.Collections;

/**
 * Factory for building an authenticated Google Sheets API v4 client using a service account JSON key.
 */
public final class SheetsClientFactory {
    public static final String DEFAULT_CREDENTIALS_PATH = "credentials.json";
    private static final String APPLICATION_NAME = "RFID Smart Student Ledger";

    private SheetsClientFactory() {
    }

    public static Sheets createDefault() throws IOException, GeneralSecurityException {
        return create(DEFAULT_CREDENTIALS_PATH);
    }

    public static Sheets create(String credentialsPath) throws IOException, GeneralSecurityException {
        String effectivePath = (credentialsPath == null || credentialsPath.isBlank())
                ? DEFAULT_CREDENTIALS_PATH
                : credentialsPath.trim();
        Path path = Paths.get(effectivePath);
        if (!Files.exists(path)) {
            throw new IOException("Service account credentials file not found: " + path.toAbsolutePath());
        }

        GoogleCredentials credentials;
        try (InputStream in = Files.newInputStream(path)) {
            credentials = GoogleCredentials.fromStream(in)
                    .createScoped(Collections.singletonList(SheetsScopes.SPREADSHEETS));
        }

        NetHttpTransport transport = GoogleNetHttpTransport.newTrustedTransport();
        return new Sheets.Builder(transport, GsonFactory.getDefaultInstance(), new HttpCredentialsAdapter(credentials))
                .setApplicationName(APPLICATION_NAME)
                .build();
    }
}
