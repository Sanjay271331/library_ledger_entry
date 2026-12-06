package com.ledger;

/**
 * Abstraction for obtaining the current date and time strings.
 */
public interface TimeProvider {
    String today();

    String now();
}
