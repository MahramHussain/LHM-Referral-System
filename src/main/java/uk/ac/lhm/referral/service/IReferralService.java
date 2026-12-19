package uk.ac.lhm.referral.service;

import java.util.List;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.TransmissionReceipt;

/** Practitioner operations from Figure 5. Non-Boolean rejections raise ReferralWorkflowException. */
public interface IReferralService {
    Referral initiateReferral(String patientId, String practitionerId, String centreId);
    List<MedicalDocument> reviewMedicalHistory(String patientId);
    boolean attachDocument(String referralId, String documentId);
    boolean preparePackage(String referralId);
    boolean validateReferral(String referralId);
    TransmissionReceipt submitReferral(String referralId);
    boolean notifyPatient(String referralId);
}
