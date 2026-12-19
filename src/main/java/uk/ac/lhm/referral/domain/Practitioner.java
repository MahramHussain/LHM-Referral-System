package uk.ac.lhm.referral.domain;

public final class Practitioner extends Person {
    private final String practitionerId;
    private final boolean authorised;

    public Practitioner(String practitionerId, String name, boolean authorised) {
        super(name);
        this.practitionerId = DomainValues.requireText(practitionerId, "practitionerId");
        this.authorised = authorised;
    }

    public String practitionerId() {
        return practitionerId;
    }

    public boolean isAuthorised() {
        return authorised;
    }
}
