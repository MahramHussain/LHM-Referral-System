package uk.ac.lhm.referral.domain;

public interface IReferralExchange {
    TransmissionReceipt transmit(ReferralPackage pkg, MedicalCentre centre, String submissionId);
}
