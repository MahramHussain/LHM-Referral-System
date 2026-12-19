package uk.ac.lhm.referral.service;

import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import uk.ac.lhm.referral.domain.MedicalCentre;
import uk.ac.lhm.referral.domain.Patient;
import uk.ac.lhm.referral.domain.Practitioner;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralPackage;
import uk.ac.lhm.referral.domain.SpecialistReferralPackage;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;

/** One instance per single-threaded application, shared by all practitioner sessions. */
public final class ReferralRegistry {
    private final Clock clock;
    private final Function<String, Patient> patients;
    private final Function<String, MedicalCentre> centres;
    private final Map<String, Referral> referrals = new HashMap<>();
    private final Set<String> notificationClaims = new HashSet<>();
    private final Set<String> reviewedReferrals = new HashSet<>();
    private long submissionSequence;
    private boolean submissionPending;

    public ReferralRegistry(Clock clock, Function<String, Patient> patients, Function<String, MedicalCentre> centres) {
        this.clock = Objects.requireNonNull(clock);
        this.patients = Objects.requireNonNull(patients);
        this.centres = Objects.requireNonNull(centres);
    }

    Patient patient(String id) {
        Patient patient = patients.apply(id);
        return patient != null && patient.patientId().equals(id) ? patient : null;
    }

    MedicalCentre centre(String id) {
        try {
            MedicalCentre centre = centres.apply(id);
            return centre != null && centre.centreId().equals(id) ? centre : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    Referral create(Patient patient, Practitioner practitioner, MedicalCentre centre, String specialty) {
        String suffix = String.format(Locale.ROOT, "%03d", referrals.size() + 1);
        Referral referral = new Referral("R" + suffix, patient, practitioner, centre, clock);
        referral.installPackage(specialty == null
                ? new ReferralPackage("PKG" + suffix, referral)
                : new SpecialistReferralPackage("PKG" + suffix, referral, specialty));
        referrals.put(referral.referralId(), referral);
        return referral.snapshot();
    }

    Referral find(String id) {
        return referrals.get(id);
    }

    List<String> editableWorkflows(String patientId, String practitionerId) {
        return referrals.values().stream().filter(r -> r.patient().patientId().equals(patientId)
                && r.practitioner().practitionerId().equals(practitionerId)
                && r.effectiveOutcome() != TransmissionOutcome.UNKNOWN
                && r.effectiveOutcome() != TransmissionOutcome.CONFIRMED)
                .map(Referral::referralId)
                .toList();
    }

    void markHistoryReviewed(List<String> referralIds) {
        reviewedReferrals.addAll(referralIds);
    }

    boolean historyReviewed(String referralId) {
        return reviewedReferrals.contains(referralId);
    }

    TransmissionReceipt withSubmissionId(Function<String, TransmissionReceipt> submit) {
        // A synchronous callback must not reuse the candidate during dispatch.
        if (submissionPending) {
            throw new IllegalStateException("Submission already in progress.");
        }
        submissionPending = true;
        try {
            String id = String.format(Locale.ROOT, "S%03d", submissionSequence + 1);
            TransmissionReceipt receipt = Objects.requireNonNull(submit.apply(id));
            submissionSequence++;
            return receipt;
        } finally {
            submissionPending = false;
        }
    }

    boolean claimNotification(String referralId) {
        return notificationClaims.add(referralId);
    }

    void releaseNotification(String referralId) {
        notificationClaims.remove(referralId);
    }
}
