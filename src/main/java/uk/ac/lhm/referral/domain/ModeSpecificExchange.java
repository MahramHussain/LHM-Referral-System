package uk.ac.lhm.referral.domain;

/** Lets the package check a provider's route before reserving a submission. */
public interface ModeSpecificExchange extends IReferralExchange {
    DeliveryMode deliveryMode();
}
