package uk.ac.lhm.referral.domain;

public interface IReferralPackageService {
    void addDocument(MedicalDocument doc);

    boolean prepare();

    TransmissionReceipt transmitTo(MedicalCentre centre, String submissionId);
}
