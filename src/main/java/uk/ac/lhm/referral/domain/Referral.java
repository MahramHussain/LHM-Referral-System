package uk.ac.lhm.referral.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

public final class Referral {
    private final String referralId;
    private final Instant createdAt;
    private final Patient patient;
    private final Practitioner practitioner;
    private final MedicalCentre centre;
    private final Clock clock;
    private final boolean readOnly;
    private final Object receiptOwner = new Object();
    private final List<TransmissionReceipt> receipts = new ArrayList<>();
    private final List<TransmissionResolution> resolutions = new ArrayList<>();

    private String reason;
    private ReferralStatus status = ReferralStatus.DRAFT;
    private BigDecimal externalCharge;
    private ReferralPackage referralPackage;
    private Dispatch dispatch;

    public Referral(String referralId, Patient patient, Practitioner practitioner, MedicalCentre centre, Clock clock) {
        this.referralId = DomainValues.requireText(referralId, "referralId");
        this.patient = Objects.requireNonNull(patient, "patient");
        this.practitioner = Objects.requireNonNull(practitioner, "practitioner");
        this.centre = Objects.requireNonNull(centre, "centre");
        this.clock = Objects.requireNonNull(clock, "clock");
        createdAt = clock.instant();
        readOnly = false;
    }

    private Referral(Referral source) {
        referralId = source.referralId;
        createdAt = source.createdAt;
        patient = source.patient.snapshot();
        practitioner = source.practitioner;
        centre = source.centre.snapshot();
        clock = Clock.fixed(source.now(), ZoneOffset.UTC);
        readOnly = true;
        reason = source.reason;
        status = source.status;
        externalCharge = source.externalCharge;
        receipts.addAll(source.receipts);
        resolutions.addAll(source.resolutions);
        if (source.referralPackage != null) {
            referralPackage = source.referralPackage.snapshotFor(this);
        }
    }

    public String referralId() {
        return referralId;
    }

    public String reason() {
        return reason;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public ReferralStatus status() {
        return status;
    }

    public BigDecimal externalCharge() {
        return externalCharge;
    }

    public Patient patient() {
        return patient;
    }

    public Practitioner practitioner() {
        return practitioner;
    }

    public MedicalCentre centre() {
        return centre;
    }

    public ReferralPackage referralPackage() {
        return referralPackage;
    }

    public List<TransmissionReceipt> receipts() {
        return List.copyOf(receipts);
    }

    public ReferralStatus readiness() {
        if (status == ReferralStatus.VALIDATED) {
            return ReferralStatus.VALIDATED;
        }
        return referralPackage != null && referralPackage.status() == PackageStatus.PREPARED
                ? ReferralStatus.PREPARED : ReferralStatus.DRAFT;
    }

    public TransmissionOutcome effectiveOutcome() {
        if (receipts.isEmpty()) {
            return null;
        }
        TransmissionReceipt latest = receipts.get(receipts.size() - 1);
        if (!resolutions.isEmpty()) {
            TransmissionResolution decision = resolutions.get(resolutions.size() - 1);
            if (decision.submissionId().equals(latest.submissionId())) {
                return decision.outcome();
            }
        }
        return latest.outcome();
    }

    public List<TransmissionResolution> resolutions() {
        return List.copyOf(resolutions);
    }

    /** Only the trusted workflow holds a writable referral. A decision never replaces a receipt. */
    public void applyResolution(TransmissionResolution decision) {
        requireWritable();
        Objects.requireNonNull(decision, "decision");
        if (dispatch != null || effectiveOutcome() != TransmissionOutcome.UNKNOWN) {
            throw new IllegalStateException("No unresolved transmission");
        }
        TransmissionReceipt latest = receipts.get(receipts.size() - 1);
        if (!centre.centreId().equals(decision.centreId()) || !referralId.equals(decision.referralId())
                || !latest.submissionId().equals(decision.submissionId())
                || decision.outcome() == TransmissionOutcome.UNKNOWN) {
            throw new IllegalArgumentException("A matching definitive decision is required");
        }
        resolutions.add(decision);
        status = decision.outcome() == TransmissionOutcome.CONFIRMED
                ? ReferralStatus.CONFIRMED : ReferralStatus.FAILED;
    }

    public Referral snapshot() {
        return new Referral(this);
    }

    void requireSnapshotOf(Referral owner) {
        if (!readOnly || !referralId.equals(owner.referralId)
                || !patient.patientId().equals(owner.patient.patientId())) {
            throw new IllegalArgumentException("Package copies require a matching read-only referral");
        }
    }

    public void installPackage(ReferralPackage pkg) {
        requireEditable();
        if (Objects.requireNonNull(pkg, "pkg").referral() != this) {
            throw new IllegalArgumentException("Package belongs to a different referral");
        }
        if (referralPackage != null) {
            throw new IllegalStateException("Referral already owns a package");
        }
        referralPackage = pkg;
    }

    public void changeReason(String value) {
        requireEditable();
        reason = DomainValues.requireText(value, "reason");
        invalidateReadiness();
    }

    public void changeExternalCharge(BigDecimal amount) {
        requireEditable();
        if (amount != null && amount.signum() < 0) {
            throw new IllegalArgumentException("External charge cannot be negative");
        }
        externalCharge = amount;
        invalidateReadiness();
    }

    public void invalidateReadiness() {
        requireEditable();
        status = ReferralStatus.DRAFT;
        if (referralPackage != null) {
            referralPackage.clearPreparation();
        }
    }

    public boolean validate() {
        return hasPreparedEvidence() && hasRequiredDetails();
    }

    private boolean hasPreparedEvidence() {
        return referralPackage != null && referralPackage.status() == PackageStatus.PREPARED
                && referralPackage.isComplete();
    }

    private boolean hasRequiredDetails() {
        return practitioner.isAuthorised() && reason != null;
    }

    public boolean markValidated() {
        requireEditable();
        if (!hasPreparedEvidence()) {
            if (readiness() != ReferralStatus.DRAFT) {
                invalidateReadiness();
            }
            return false;
        }
        if (!hasRequiredDetails()) {
            return false;
        }
        status = ReferralStatus.VALIDATED;
        return true;
    }

    public void recordReceipt(TransmissionReceipt receipt) {
        requireWritable();
        Objects.requireNonNull(receipt, "receipt");
        requireActiveDispatch(receipt.submissionId());
        if (dispatch.result == null) {
            throw new IllegalStateException("The exchange has not returned yet");
        }
        if (receipt != dispatch.result) {
            throw new IllegalArgumentException("Only the returned dispatch receipt can be recorded");
        }
        receipts.add(receipt);
        status = switch (receipt.outcome()) {
            case CONFIRMED -> ReferralStatus.CONFIRMED;
            case FAILED -> ReferralStatus.FAILED;
            case UNKNOWN -> ReferralStatus.UNKNOWN;
        };
        dispatch = null;
    }

    Instant now() {
        return clock.instant();
    }

    void requireEditablePackage(ReferralPackage pkg) {
        requireEditable();
        requireInstalledPackage(pkg);
    }

    void markPrepared() {
        status = ReferralStatus.PREPARED;
    }

    Dispatch beginDispatch(String submissionId) {
        requireEditable();
        if (status != ReferralStatus.VALIDATED) {
            throw new IllegalStateException("A prepared and validated referral is required");
        }
        if (!validate()) {
            invalidateReadiness();
            throw new IllegalStateException("Referral is no longer ready for dispatch");
        }
        if (receipts.stream().anyMatch(receipt -> receipt.submissionId().equals(submissionId))) {
            throw new IllegalArgumentException("Submission ID has already been used for this referral");
        }
        dispatch = new Dispatch(submissionId, receipts.size() + 1, now());
        return dispatch;
    }

    private void requireExchanging(ReferralPackage pkg, String submissionId) {
        requireInstalledPackage(pkg);
        requireActiveDispatch(submissionId);
        if (dispatch.result != null) {
            throw new IllegalStateException("The exchange has already returned");
        }
    }

    Consumer<Boolean> claimReception(ReferralPackage pkg, String submissionId) {
        requireExchanging(pkg, submissionId);
        if (dispatch.reception != null) {
            throw new IllegalStateException("The centre has already been called for this submission");
        }
        // Claim before the callback, including when it re-enters or throws.
        dispatch.reception = TransmissionOutcome.UNKNOWN;
        return dispatch::acknowledge;
    }

    private void requireActiveDispatch(String submissionId) {
        if (dispatch == null) {
            throw new IllegalStateException("There is no active dispatch to record");
        }
        if (!dispatch.submissionId.equals(submissionId)) {
            throw new IllegalArgumentException("Submission ID does not match the active dispatch");
        }
    }

    TransmissionReceipt createReceipt(ReferralPackage pkg, String submissionId, TransmissionOutcome outcome) {
        requireWritable();
        requireExchanging(pkg, submissionId);
        return new TransmissionReceipt(receiptOwner, submissionId, dispatch.attemptNo, dispatch.sentAt, outcome);
    }

    private void requireInstalledPackage(ReferralPackage pkg) {
        if (referralPackage != pkg) {
            throw new IllegalStateException("The package must be installed on its owner");
        }
    }

    private void requireEditable() {
        requireWritable();
        TransmissionOutcome outcome = effectiveOutcome();
        if (dispatch != null || outcome == TransmissionOutcome.CONFIRMED || outcome == TransmissionOutcome.UNKNOWN) {
            throw new IllegalStateException("Referral is locked by its transmission state");
        }
    }

    private void requireWritable() {
        if (readOnly) {
            throw new IllegalStateException("Referral snapshot is read-only");
        }
    }

    /** Only the package starting the exchange receives the handle to finish it. */
    final class Dispatch {
        private final String submissionId;
        private final int attemptNo;
        private final Instant sentAt;
        private TransmissionOutcome reception;
        private TransmissionReceipt result;

        private Dispatch(String submissionId, int attemptNo, Instant sentAt) {
            this.submissionId = submissionId;
            this.attemptNo = attemptNo;
            this.sentAt = sentAt;
        }

        private void acknowledge(boolean acknowledged) {
            if (reception != TransmissionOutcome.UNKNOWN || result != null) {
                throw new IllegalStateException("No outstanding centre acknowledgement");
            }
            reception = acknowledged ? TransmissionOutcome.CONFIRMED : TransmissionOutcome.FAILED;
        }

        TransmissionReceipt finish(TransmissionReceipt candidate) {
            if (result != null) {
                throw new IllegalStateException("The exchange has already returned");
            }
            result = accepts(candidate) ? candidate
                    : new TransmissionReceipt(receiptOwner, submissionId, attemptNo, sentAt, TransmissionOutcome.UNKNOWN);
            return result;
        }

        private boolean accepts(TransmissionReceipt receipt) {
            if (receipt == null || !receipt.belongsTo(receiptOwner) || !submissionId.equals(receipt.submissionId())
                    || receipt.attemptNo() != attemptNo || !sentAt.equals(receipt.sentAt())) {
                return false;
            }
            return switch (receipt.outcome()) {
                case CONFIRMED -> reception == TransmissionOutcome.CONFIRMED;
                case FAILED -> reception == null || reception == TransmissionOutcome.FAILED;
                case UNKNOWN -> true;
            };
        }
    }
}
