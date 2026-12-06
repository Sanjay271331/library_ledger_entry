package com.ledger;

/**
 * Deterministic {@link TimeProvider} for unit tests.
 */
public class FixedTimeProvider implements TimeProvider {
    private String currentDate;
    private String currentTime;

    public FixedTimeProvider(String currentDate, String currentTime) {
        this.currentDate = currentDate;
        this.currentTime = currentTime;
    }

    public void setDate(String currentDate) {
        this.currentDate = currentDate;
    }

    public void setTime(String currentTime) {
        this.currentTime = currentTime;
    }

    @Override
    public String today() {
        return currentDate;
    }

    @Override
    public String now() {
        return currentTime;
    }
}
