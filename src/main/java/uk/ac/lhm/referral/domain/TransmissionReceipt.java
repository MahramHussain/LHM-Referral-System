package uk.ac.lhm.referral.domain;

import java.time.Instant;
import java.util.Objects;

public final class TransmissionReceipt {
    private final Object ownerKey;
    private final String receiptId;
    private final String submissionId;
    private final int attemptNo;
    private final Instant sentAt;
    private final TransmissionOutcome outcome;

    TransmissionReceipt(Object ownerKey, String submissionId, int attemptNo,
                        Instant sentAt, TransmissionOutcome outcome) {
        this.ownerKey = Objects.requireNonNull(ownerKey, "ownerKey");
        this.submissionId = DomainValues.requireText(submissionId, "submissionId");
        this.receiptId = "RCPT-" + this.submissionId;
        if (attemptNo < 1) {
            throw new IllegalArgumentException("Attempt number must be positive");
        }
        this.attemptNo = attemptNo;
        this.sentAt = Objects.requireNonNull(sentAt, "sentAt");
        this.outcome = Objects.requireNonNull(outcome, "outcome");
    }

    public String receiptId() {
        return receiptId;
    }

    public String submissionId() {
        return submissionId;
    }

    public int attemptNo() {
        return attemptNo;
    }

    public Instant sentAt() {
        return sentAt;
    }

    public TransmissionOutcome outcome() {
        return outcome;
    }

    /** Success denotes technical confirmation of this attempt. */
    public boolean isSuccessful() {
        return outcome == TransmissionOutcome.CONFIRMED;
    }

    boolean belongsTo(Object referralKey) {
        return ownerKey == referralKey;
    }
}
