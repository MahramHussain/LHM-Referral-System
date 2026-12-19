package uk.ac.lhm.referral.integration;

import java.util.List;
import uk.ac.lhm.referral.domain.MedicalDocument;

public interface IClinicalDocumentAccess {
    /** Returns read-only history, possibly empty. Forbidden history raises SecurityException. */
    List<MedicalDocument> fetchHistory(String patientId);

    /** Internal attachment lookup. Missing and inaccessible records both return null. */
    MedicalDocument fetchDocument(String documentId);

    boolean verifyEligibility(String documentId, String patientId, String practitionerId);
}
