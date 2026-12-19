package uk.ac.lhm.referral.integration;

public interface IPatientNotification {
    /** The caller verifies referral ownership and confirmation before requesting delivery. */
    boolean notifyPatient(String patientId, String referralId);
}
