package uk.ac.lhm.referral.domain;

import java.util.Objects;

/** Destination evidence is distinct from the original transmission receipt. */
public record TransmissionResolution(String centreId, String referralId, String submissionId,
                                     TransmissionOutcome outcome) {
    public TransmissionResolution {
        centreId = DomainValues.requireText(centreId, "centreId");
        referralId = DomainValues.requireText(referralId, "referralId");
        submissionId = DomainValues.requireText(submissionId, "submissionId");
        Objects.requireNonNull(outcome, "outcome");
    }
}
