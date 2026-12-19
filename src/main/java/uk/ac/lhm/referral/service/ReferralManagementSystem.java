package uk.ac.lhm.referral.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalCentre;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.ModeSpecificExchange;
import uk.ac.lhm.referral.domain.Patient;
import uk.ac.lhm.referral.domain.Practitioner;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralPackage;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;
import uk.ac.lhm.referral.domain.TransmissionResolution;
import uk.ac.lhm.referral.integration.IClinicalDocumentAccess;
import uk.ac.lhm.referral.integration.IPatientNotification;
import uk.ac.lhm.referral.integration.ITransmissionReconciliation;

/** One practitioner session. Only snapshots and immutable results cross the service boundary. */
public final class ReferralManagementSystem implements IReferralService {
    private static final String DENIED = "Request unavailable or not authorised.";
    private final ReferralRegistry registry;
    private final Practitioner practitioner;
    private final BiPredicate<Practitioner, Patient> access;
    private final BiFunction<Practitioner, Patient, IClinicalDocumentAccess> documents;
    private final Map<DeliveryMode, ModeSpecificExchange> gateways;
    private final ITransmissionReconciliation reconciliation;
    private final IPatientNotification notification;
    private final Consumer<String> diagnostics;

    public ReferralManagementSystem(ReferralRegistry registry, Practitioner practitioner,
            BiPredicate<Practitioner, Patient> access,
            BiFunction<Practitioner, Patient, IClinicalDocumentAccess> documents,
            Map<DeliveryMode, ModeSpecificExchange> gateways,
            ITransmissionReconciliation reconciliation, IPatientNotification notification,
            Consumer<String> diagnostics) {
        this.registry = Objects.requireNonNull(registry);
        this.practitioner = Objects.requireNonNull(practitioner);
        this.access = Objects.requireNonNull(access);
        this.documents = Objects.requireNonNull(documents);
        this.gateways = Map.copyOf(gateways);
        this.reconciliation = Objects.requireNonNull(reconciliation);
        this.notification = notification;
        this.diagnostics = Objects.requireNonNull(diagnostics);
    }

    @Override
    public Referral initiateReferral(String patientId, String practitionerId, String centreId) {
        return initiate(patientId, practitionerId, centreId, null);
    }

    public Referral initiateSpecialistReferral(String patientId, String practitionerId,
                                               String centreId, String specialty) {
        if (blank(specialty)) {
            throw new ReferralWorkflowException("A specialty is required.");
        }
        return initiate(patientId, practitionerId, centreId, specialty);
    }

    private Referral initiate(String patientId, String practitionerId, String centreId, String specialty) {
        if (!practitioner.practitionerId().equals(practitionerId) || blank(centreId)) {
            throw new ReferralWorkflowException(DENIED);
        }
        Patient patient = permittedPatient(patientId);
        MedicalCentre centre = registry.centre(centreId);
        if (centre == null) {
            throw new ReferralWorkflowException(DENIED);
        }
        return registry.create(patient, practitioner, centre, specialty);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private Patient permittedPatient(String id) {
        if (!practitioner.isAuthorised() || blank(id)) {
            throw new ReferralWorkflowException(DENIED);
        }
        try {
            Patient patient = registry.patient(id);
            if (patient != null && access.test(practitioner, patient)) {
                return patient;
            }
        } catch (RuntimeException unavailable) {
            throw new ReferralWorkflowException(DENIED);
        }
        throw new ReferralWorkflowException(DENIED);
    }

    private Referral owned(String id) {
        Referral referral = byPractitioner(id);
        permittedPatient(referral.patient().patientId());
        return referral;
    }

    private Referral byPractitioner(String id) {
        Referral referral = registry.find(id);
        if (referral == null || !referral.practitioner().practitionerId().equals(practitioner.practitionerId())) {
            throw new ReferralWorkflowException(DENIED);
        }
        return referral;
    }

    private void report(String message) {
        try {
            diagnostics.accept(message);
        } catch (RuntimeException unavailable) {
            // Reporting cannot undo a command or hide the result of a real transmission.
        }
    }

    private boolean reject(String reason) {
        report(reason);
        return false;
    }

    private Referral editable(String id) {
        Referral referral = owned(id);
        if (referral.effectiveOutcome() == TransmissionOutcome.UNKNOWN
                || referral.effectiveOutcome() == TransmissionOutcome.CONFIRMED) {
            throw new ReferralWorkflowException("Transmission state prevents changes.");
        }
        return referral;
    }

    private boolean edit(String id, String failure, Predicate<Referral> command) {
        try {
            return command.test(editable(id)) || reject(failure);
        } catch (ReferralWorkflowException denied) {
            return reject(denied.getMessage());
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return reject(failure);
        }
    }

    public boolean setReferralReason(String referralId, String reason) {
        return edit(referralId, "Enter a nonblank referral reason.", referral -> {
            referral.changeReason(reason);
            return true;
        });
    }

    public boolean setExternalCharge(String referralId, BigDecimal amount) {
        return edit(referralId, "External charge must be absent or nonnegative.", referral -> {
            referral.changeExternalCharge(amount);
            return true;
        });
    }

    public boolean removeDocument(String referralId, String documentId) {
        return edit(referralId, "Document cannot be removed.",
                referral -> referral.referralPackage().removeDocument(documentId));
    }

    private MedicalDocument eligible(IClinicalDocumentAccess source, String id, String patientId) {
        MedicalDocument record;
        try {
            record = source.fetchDocument(id);
        } catch (RuntimeException unavailable) {
            throw new ReferralWorkflowException("Document unavailable.");
        }
        if (record == null || record.isSnapshot() || !id.equals(record.documentId())
                || !record.belongsTo(patientId)) {
            throw new ReferralWorkflowException("Document unavailable.");
        }
        if (!record.isShareable()) {
            throw new ReferralWorkflowException("Document sharing is not authorised.");
        }
        if (!record.isCurrent()) {
            throw new ReferralWorkflowException("Document verification is not current.");
        }
        try {
            if (source.verifyEligibility(id, patientId, practitioner.practitionerId())) {
                return record;
            }
        } catch (RuntimeException unavailable) {
            throw new ReferralWorkflowException("Document unavailable.");
        }
        throw new ReferralWorkflowException("Document ineligible.");
    }

    @Override
    public boolean attachDocument(String referralId, String documentId) {
        return edit(referralId, "Document unavailable or already attached.", referral -> {
            if (!registry.historyReviewed(referralId)) {
                throw new ReferralWorkflowException("Review medical history before attaching documents.");
            }
            if (blank(documentId)) {
                return false;
            }
            IClinicalDocumentAccess source;
            try {
                source = documents.apply(practitioner, referral.patient());
            } catch (RuntimeException unavailable) {
                return false;
            }
            MedicalDocument record = eligible(source, documentId, referral.patient().patientId());
            referral.referralPackage().addDocument(record);
            return true;
        });
    }

    @Override
    public boolean preparePackage(String referralId) {
        return edit(referralId, "Check required evidence and package details.", referral -> {
            ReferralPackage pkg = referral.referralPackage();
            if (!pkg.isComplete()) {
                referral.invalidateReadiness();
                return false;
            }
            return pkg.prepare();
        });
    }

    @Override
    public boolean validateReferral(String referralId) {
        return edit(referralId, "Check the reason and prepare current evidence before validation.",
                Referral::markValidated);
    }

    private boolean currentEvidence(Referral referral) {
        try {
            IClinicalDocumentAccess source = documents.apply(practitioner, referral.patient());
            for (MedicalDocument selected : referral.referralPackage().documents()) {
                MedicalDocument fresh = eligible(source, selected.documentId(), referral.patient().patientId());
                if (!fresh.belongsTo(selected.patient().patientId())
                        || !selected.title().equals(fresh.title())
                        || selected.isShareable() != fresh.isShareable()
                        || !Objects.equals(selected.lastVerified(), fresh.lastVerified())) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override
    public TransmissionReceipt submitReferral(String referralId) {
        Referral referral = owned(referralId);
        if (referral.effectiveOutcome() == TransmissionOutcome.UNKNOWN) {
            throw new ReferralWorkflowException("Reconcile the uncertain attempt before retrying.");
        }
        if (referral.effectiveOutcome() == TransmissionOutcome.CONFIRMED) {
            throw new ReferralWorkflowException("Transmission already confirmed.");
        }
        if (referral.status() != ReferralStatus.VALIDATED) {
            throw new ReferralWorkflowException("Prepare and validate before submission.");
        }
        MedicalCentre centre = referral.centre();
        if (registry.centre(centre.centreId()) != centre) {
            throw new ReferralWorkflowException(DENIED);
        }
        if (!currentEvidence(referral) || !referral.validate()) {
            referral.invalidateReadiness();
            throw new ReferralWorkflowException("Review and replace changed or unavailable evidence, then prepare again.");
        }

        ModeSpecificExchange gateway = gateways.get(centre.deliveryMode());
        ReferralPackage pkg = referral.referralPackage();
        TransmissionReceipt receipt;
        try {
            if (gateway == null || gateway.deliveryMode() != centre.deliveryMode()) {
                throw new ReferralWorkflowException("No compatible exchange is configured.");
            }
            pkg.setGateway(gateway);
            receipt = registry.withSubmissionId(id -> pkg.transmitTo(centre, id));
        } catch (ReferralWorkflowException rejected) {
            throw rejected;
        } catch (RuntimeException rejected) {
            throw new ReferralWorkflowException("Submission preflight rejected.");
        }
        // Complete the pending attempt before any optional side effect.
        referral.recordReceipt(receipt);
        reportOutcome(referral);
        return receipt;
    }

    private void reportOutcome(Referral referral) {
        TransmissionOutcome outcome = referral.effectiveOutcome();
        report(switch (outcome) {
            case CONFIRMED -> "Technical transmission confirmed. Clinical acceptance is separate.";
            case FAILED -> "Transmission failed. Correct the cause and revalidate before retrying.";
            case UNKNOWN -> "Transmission uncertain. Reconcile before retrying.";
        });
        if (outcome == TransmissionOutcome.CONFIRMED && notification != null) {
            notifyPatient(referral.referralId());
        }
    }

    @Override
    public boolean notifyPatient(String referralId) {
        Referral referral;
        Patient recipient;
        try {
            referral = byPractitioner(referralId);
            recipient = permittedPatient(referral.patient().patientId());
        } catch (ReferralWorkflowException | SecurityException denied) {
            return reject(DENIED);
        }
        if (referral.effectiveOutcome() != TransmissionOutcome.CONFIRMED
                || !recipient.notificationEnabled() || notification == null) {
            return reject("Notification is not available for this referral.");
        }
        if (!registry.claimNotification(referralId)) {
            return reject("Notification already requested.");
        }
        try {
            if (notification.notifyPatient(recipient.patientId(), referralId)) {
                return true;
            }
        } catch (RuntimeException uncertain) {
            // A lost reply does not prove non-delivery. Keep the claim to prevent duplicates.
            return reject("Notification outcome uncertain. Transmission remains confirmed.");
        }
        registry.releaseNotification(referralId);
        return reject("Notification failed. Retry notification separately.");
    }

    public TransmissionOutcome reconcileReferral(String referralId, String submissionId) {
        Referral referral = owned(referralId);
        for (TransmissionResolution recorded : referral.resolutions()) {
            if (recorded.submissionId().equals(submissionId)) {
                return recorded.outcome();
            }
        }
        List<TransmissionReceipt> history = referral.receipts();
        if (referral.effectiveOutcome() != TransmissionOutcome.UNKNOWN
                || !history.get(history.size() - 1).submissionId().equals(submissionId)) {
            throw new ReferralWorkflowException("No matching uncertain transmission.");
        }

        String centreId = referral.centre().centreId();
        TransmissionResolution reply = null;
        try {
            if (registry.centre(centreId) == referral.centre()) {
                reply = reconciliation.lookup(centreId, referralId, submissionId);
            }
        } catch (RuntimeException unavailable) {
            // The original UNKNOWN continues to block retry.
        }
        if (reply != null && reply.centreId().equals(centreId) && reply.referralId().equals(referralId)
                && reply.submissionId().equals(submissionId) && reply.outcome() != TransmissionOutcome.UNKNOWN) {
            referral.applyResolution(reply);
        }
        TransmissionOutcome outcome = referral.effectiveOutcome();
        reportOutcome(referral);
        return outcome;
    }

    public Referral getReferralSnapshot(String referralId) {
        return owned(referralId).snapshot();
    }

    @Override
    public List<MedicalDocument> reviewMedicalHistory(String patientId) {
        Patient patient = permittedPatient(patientId);
        List<String> workflows = registry.editableWorkflows(patientId, practitioner.practitionerId());
        if (workflows.isEmpty()) {
            throw new ReferralWorkflowException(DENIED);
        }
        try {
            List<MedicalDocument> history = documents.apply(practitioner, patient).fetchHistory(patientId).stream()
                    .filter(doc -> doc.belongsTo(patientId))
                    .map(doc -> doc.isSnapshot() ? doc : doc.snapshot())
                    .toList();
            registry.markHistoryReviewed(workflows);
            return history;
        } catch (RuntimeException unavailable) {
            throw new ReferralWorkflowException(DENIED);
        }
    }
}
