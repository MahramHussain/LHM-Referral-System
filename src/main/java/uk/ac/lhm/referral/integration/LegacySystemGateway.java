package uk.ac.lhm.referral.integration;

import java.io.UncheckedIOException;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalCentre;
import uk.ac.lhm.referral.domain.ModeSpecificExchange;
import uk.ac.lhm.referral.domain.ReferralPackage;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;

/** Simulates the legacy route using the destination's injected receiver. */
public final class LegacySystemGateway implements ModeSpecificExchange {
    private final String connectionId;

    public LegacySystemGateway(String connectionId) {
        if (connectionId == null || connectionId.isBlank()) {
            throw new IllegalArgumentException("connectionId is required");
        }
        this.connectionId = connectionId.strip();
    }

    public String connectionId() {
        return connectionId;
    }

    @Override
    public DeliveryMode deliveryMode() {
        return DeliveryMode.LEGACY;
    }

    @Override
    public TransmissionReceipt transmit(ReferralPackage pkg, MedicalCentre centre, String submissionId) {
        if (centre.deliveryMode() != deliveryMode()) {
            throw new IllegalArgumentException("Centre does not support the legacy route");
        }
        TransmissionOutcome outcome;
        try {
            outcome = centre.receivePackage(pkg, submissionId)
                    ? TransmissionOutcome.CONFIRMED : TransmissionOutcome.FAILED;
        } catch (UncheckedIOException missingReply) {
            outcome = TransmissionOutcome.UNKNOWN;
        }
        return pkg.createReceipt(submissionId, outcome);
    }
}
