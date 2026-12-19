package uk.ac.lhm.referral.domain;

public abstract class Person {
    private final String name;

    protected Person(String name) {
        this.name = DomainValues.requireText(name, "name");
    }

    public String name() {
        return name;
    }
}
