package com.ledger;

/**
 * Abstract base class representing a person in the institution.
 */
public abstract class Person {
    private final String name;
    private final String email;
    private final String department;

    protected Person(String name, String email, String department) {
        this.name = name == null ? "" : name.trim();
        this.email = email == null ? "" : email.trim();
        this.department = department == null ? "" : department.trim();
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public String getDepartment() {
        return department;
    }

    /**
     * Returns the primary institutional identifier for this person.
     */
    public abstract String getIdentifier();
}
