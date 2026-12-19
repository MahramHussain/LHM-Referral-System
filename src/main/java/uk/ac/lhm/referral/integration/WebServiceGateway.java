package uk.ac.lhm.referral.integration;

import java.io.UncheckedIOException;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalCentre;
import uk.ac.lhm.referral.domain.ModeSpecificExchange;
import uk.ac.lhm.referral.domain.ReferralPackage;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;

/** Simulates the web service route using the destination's injected receiver. */
public final class WebServiceGateway implements ModeSpecificExchange {
    private final String endpoint;

    public WebServiceGateway(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("endpoint is required");
        }
        this.endpoint = endpoint.strip();
    }

    public String endpoint() {
        return endpoint;
    }

    @Override
    public DeliveryMode deliveryMode() {
        return DeliveryMode.WEB_SERVICE;
    }

    @Override
    public TransmissionReceipt transmit(ReferralPackage pkg, MedicalCentre centre, String submissionId) {
        if (centre.deliveryMode() != deliveryMode()) {
            throw new IllegalArgumentException("Centre does not support the web service route");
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
