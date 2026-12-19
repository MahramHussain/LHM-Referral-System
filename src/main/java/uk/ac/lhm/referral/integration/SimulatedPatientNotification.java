package uk.ac.lhm.referral.integration;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import uk.ac.lhm.referral.domain.Patient;

/** Each eligible attempt consumes one scripted reply. No contact details or external delivery. */
public final class SimulatedPatientNotification implements IPatientNotification {
    private record Delivery(String patientId, String referralId) {}

    private final Set<Delivery> delivered = new HashSet<>();
    private final Function<String, Patient> lookup;
    private final Iterator<Boolean> replies;

    public SimulatedPatientNotification(Function<String, Patient> lookup, List<Boolean> replies) {
        this.lookup = Objects.requireNonNull(lookup, "lookup");
        this.replies = List.copyOf(replies).iterator();
    }

    @Override
    public boolean notifyPatient(String patientId, String referralId) {
        if (patientId == null || patientId.isBlank() || referralId == null || referralId.isBlank()) {
            return false;
        }
        Patient patient = lookup.apply(patientId);
        if (patient == null || !patient.patientId().equals(patientId) || !patient.notificationEnabled()) {
            return false;
        }
        String id = referralId.trim();
        Delivery delivery = new Delivery(patientId, id);
        if (patient.hasReceivedNotification(id)) {
            delivered.add(delivery);
            return false;
        }
        if (delivered.contains(delivery) || !replies.hasNext() || !replies.next()) {
            return false;
        }
        patient.receiveNotification(id);
        delivered.add(delivery);
        return true;
    }
}
