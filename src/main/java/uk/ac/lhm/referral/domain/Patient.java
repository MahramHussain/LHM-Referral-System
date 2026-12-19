package uk.ac.lhm.referral.domain;

import java.util.HashSet;
import java.util.Set;

public final class Patient extends Person {
    private final String patientId;
    private final boolean notificationEnabled;
    private final boolean readOnly;
    private final Set<String> receivedNotifications = new HashSet<>();

    public Patient(String patientId, String name, boolean notificationEnabled) {
        this(patientId, name, notificationEnabled, false);
    }

    private Patient(String patientId, String name, boolean notificationEnabled, boolean readOnly) {
        super(name);
        this.patientId = DomainValues.requireText(patientId, "patientId");
        this.notificationEnabled = notificationEnabled;
        this.readOnly = readOnly;
    }

    public String patientId() {
        return patientId;
    }

    public boolean notificationEnabled() {
        return notificationEnabled;
    }

    public boolean hasReceivedNotification(String referralId) {
        return receivedNotifications.contains(referralId);
    }

    public void receiveNotification(String referralId) {
        if (readOnly || !notificationEnabled) {
            throw new IllegalStateException("Patient cannot receive notifications in this context");
        }
        receivedNotifications.add(DomainValues.requireText(referralId, "referralId"));
    }

    Patient snapshot() {
        return new Patient(patientId, name(), notificationEnabled, true);
    }
}
