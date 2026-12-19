package uk.ac.lhm.referral.domain;

/** Test double with an explicit route so dispatch exercises the same preflight as production. */
public record ScriptedExchange(DeliveryMode deliveryMode, IReferralExchange script)
        implements ModeSpecificExchange {
    @Override
    public TransmissionReceipt transmit(ReferralPackage pkg, MedicalCentre centre, String submissionId) {
        return script.transmit(pkg, centre, submissionId);
    }
}
