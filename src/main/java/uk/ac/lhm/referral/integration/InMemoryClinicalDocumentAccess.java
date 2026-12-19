package uk.ac.lhm.referral.integration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.Patient;
import uk.ac.lhm.referral.domain.Practitioner;

/** One trusted caller supplies the practitioner and permitted patient for this adapter. */
public final class InMemoryClinicalDocumentAccess implements IClinicalDocumentAccess {
    private final Practitioner practitioner;
    private final String permittedPatientId;
    private final Map<String, MedicalDocument> records = new LinkedHashMap<>();

    public InMemoryClinicalDocumentAccess(Practitioner practitioner, Patient permittedPatient,
                                          List<MedicalDocument> documents) {
        this.practitioner = Objects.requireNonNull(practitioner, "practitioner");
        permittedPatientId = Objects.requireNonNull(permittedPatient, "permittedPatient").patientId();
        for (MedicalDocument document : documents) {
            if (document.isSnapshot()) {
                throw new IllegalArgumentException("History snapshots cannot serve as EDMS records");
            }
            if (records.putIfAbsent(document.documentId(), document) != null) {
                throw new IllegalArgumentException("Duplicate document ID");
            }
        }
    }

    @Override
    public List<MedicalDocument> fetchHistory(String patientId) {
        if (!practitioner.isAuthorised() || !permittedPatientId.equals(patientId)) {
            throw new SecurityException("History access denied");
        }
        return records.values().stream()
                .filter(document -> document.belongsTo(permittedPatientId))
                .map(MedicalDocument::snapshot)
                .toList();
    }

    @Override
    public MedicalDocument fetchDocument(String documentId) {
        if (!practitioner.isAuthorised()) {
            return null;
        }
        MedicalDocument document = records.get(documentId);
        return document != null && document.belongsTo(permittedPatientId) ? document : null;
    }

    @Override
    public boolean verifyEligibility(String documentId, String patientId, String practitionerId) {
        if (!practitioner.practitionerId().equals(practitionerId) || !permittedPatientId.equals(patientId)) {
            return false;
        }
        MedicalDocument document = fetchDocument(documentId);
        return document != null && document.isShareable() && document.isCurrent();
    }
}
