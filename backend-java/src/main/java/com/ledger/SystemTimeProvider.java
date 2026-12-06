package com.ledger;

import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * System clock implementation fixed to the {@code Asia/Kolkata} timezone.
 */
public class SystemTimeProvider implements TimeProvider {
    public static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    @Override
    public String today() {
        return ZonedDateTime.now(IST_ZONE).format(DATE_FORMAT);
    }

    @Override
    public String now() {
        return ZonedDateTime.now(IST_ZONE).format(TIME_FORMAT);
    }
}
