package uk.ac.lhm.referral.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class ReferralPackage implements IReferralPackageService {
    private final String packageId;
    private final Referral referral;
    private final Map<String, MedicalDocument> documents = new LinkedHashMap<>();

    private Instant preparedAt;
    private PackageStatus status = PackageStatus.DRAFT;
    private IReferralExchange gateway;

    public ReferralPackage(String packageId, Referral referral) {
        this.packageId = DomainValues.requireText(packageId, "packageId");
        this.referral = Objects.requireNonNull(referral, "referral");
    }

    ReferralPackage(Referral referralView, ReferralPackage source) {
        referralView.requireSnapshotOf(source.referral);
        packageId = source.packageId;
        referral = referralView;
        preparedAt = source.preparedAt;
        status = source.status;
        source.documents.forEach((id, doc) -> {
            Patient owner = doc.patient() == source.referral.patient()
                    ? referralView.patient() : doc.patient().snapshot();
            documents.put(id, doc.snapshot(owner));
        });
    }

    public final String packageId() {
        return packageId;
    }

    public final Referral referral() {
        return referral;
    }

    public final Instant preparedAt() {
        return preparedAt;
    }

    public final PackageStatus status() {
        return status;
    }

    public final List<MedicalDocument> documents() {
        return List.copyOf(documents.values());
    }

    @Override
    public final void addDocument(MedicalDocument doc) {
        referral.requireEditablePackage(this);
        Objects.requireNonNull(doc, "doc");
        // Snapshot validation uses isEligible too, so reject historical views only on attachment.
        if (doc.isSnapshot()) {
            throw new IllegalArgumentException("Historical documents cannot be attached to a live package");
        }
        if (!isEligible(doc)) {
            throw new IllegalArgumentException("Document does not meet package eligibility");
        }
        if (documents.putIfAbsent(doc.documentId(), doc) != null) {
            throw new IllegalArgumentException("Document is already attached");
        }
        referral.invalidateReadiness();
    }

    public final boolean removeDocument(String documentId) {
        referral.requireEditablePackage(this);
        String id = DomainValues.requireText(documentId, "documentId");
        if (documents.remove(id) == null) {
            return false;
        }
        referral.invalidateReadiness();
        return true;
    }

    /** Checks the selected evidence. Subtypes may require additional details at preparation. */
    public final boolean isComplete() {
        return !documents.isEmpty() && documents.values().stream().allMatch(this::isEligible);
    }

    @Override
    public boolean prepare() {
        referral.requireEditablePackage(this);
        if (!isComplete()) {
            referral.invalidateReadiness();
            return false;
        }
        preparedAt = referral.now();
        status = PackageStatus.PREPARED;
        referral.markPrepared();
        return true;
    }

    public final void setGateway(IReferralExchange gateway) {
        referral.requireEditablePackage(this);
        this.gateway = Objects.requireNonNull(gateway, "gateway");
    }

    @Override
    public final TransmissionReceipt transmitTo(MedicalCentre centre, String submissionId) {
        referral.requireEditablePackage(this);
        if (centre != referral.centre()) {
            throw new IllegalArgumentException("Destination does not match the referral");
        }
        IReferralExchange selected = gateway;
        if (selected == null) {
            throw new IllegalStateException("A configured exchange gateway is required");
        }
        if (!(selected instanceof ModeSpecificExchange provider)
                || provider.deliveryMode() != centre.deliveryMode()) {
            throw new IllegalStateException("The gateway must declare the destination delivery mode");
        }
        String id = DomainValues.requireSubmissionId(submissionId);
        Referral.Dispatch dispatch = referral.beginDispatch(id);
        TransmissionReceipt candidate;
        try {
            candidate = selected.transmit(this, centre, id);
        } catch (RuntimeException lostReply) {
            // After delegation, an exception cannot establish non-delivery.
            candidate = null;
        }
        return dispatch.finish(candidate);
    }

    /** Creates a candidate during delegation. Only the result of transmitTo can be recorded. */
    public final TransmissionReceipt createReceipt(String submissionId, TransmissionOutcome outcome) {
        return referral.createReceipt(this, submissionId, outcome);
    }

    void clearPreparation() {
        status = PackageStatus.DRAFT;
        preparedAt = null;
    }

    ReferralPackage snapshotFor(Referral referralView) {
        return new ReferralPackage(referralView, this);
    }

    private boolean isEligible(MedicalDocument doc) {
        return doc.belongsTo(referral.patient().patientId()) && doc.isShareable() && doc.isCurrent();
    }
}
