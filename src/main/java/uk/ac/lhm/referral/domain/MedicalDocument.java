package uk.ac.lhm.referral.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;

public final class MedicalDocument {
    private static final Duration FRESHNESS_WINDOW = Duration.ofDays(30);

    private final String documentId;
    private final String title;
    private final Patient patient;
    private final boolean shareAuthorised;
    private final Instant lastVerified;
    private final Clock clock;
    private final boolean snapshot;

    public MedicalDocument(String documentId, String title, Patient patient,
                           boolean shareAuthorised, Instant lastVerified, Clock clock) {
        this(documentId, title, patient, shareAuthorised, lastVerified, clock, false);
    }

    private MedicalDocument(String documentId, String title, Patient patient,
                            boolean shareAuthorised, Instant lastVerified, Clock clock, boolean snapshot) {
        this.documentId = DomainValues.requireText(documentId, "documentId");
        this.title = DomainValues.requireText(title, "title");
        this.patient = Objects.requireNonNull(patient, "patient");
        this.shareAuthorised = shareAuthorised;
        this.lastVerified = lastVerified;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.snapshot = snapshot;
    }

    public String documentId() {
        return documentId;
    }

    public String title() {
        return title;
    }

    public Patient patient() {
        return patient;
    }

    public Instant lastVerified() {
        return lastVerified;
    }

    public boolean isShareable() {
        return shareAuthorised;
    }

    public boolean isCurrent() {
        Instant now = clock.instant();
        return lastVerified != null && !lastVerified.isAfter(now)
                && !lastVerified.isBefore(now.minus(FRESHNESS_WINDOW));
    }

    public boolean belongsTo(String patientId) {
        return patient.patientId().equals(patientId);
    }

    /** History freezes freshness at observation time and cannot notify the live patient. */
    public MedicalDocument snapshot() {
        return snapshot(patient.snapshot());
    }

    public boolean isSnapshot() {
        return snapshot;
    }

    MedicalDocument snapshot(Patient patientView) {
        Clock viewClock = Clock.fixed(clock.instant(), ZoneOffset.UTC);
        return new MedicalDocument(documentId, title, patientView, shareAuthorised, lastVerified, viewClock, true);
    }
}
