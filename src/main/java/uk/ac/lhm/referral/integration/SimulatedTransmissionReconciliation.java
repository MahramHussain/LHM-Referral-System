package uk.ac.lhm.referral.integration;

import java.util.ArrayList;
import java.util.List;
import uk.ac.lhm.referral.domain.TransmissionResolution;

/** In-memory destination replies. A lookup consumes only the next matching entry. */
public final class SimulatedTransmissionReconciliation implements ITransmissionReconciliation {
    private final List<TransmissionResolution> replies;

    public SimulatedTransmissionReconciliation(List<TransmissionResolution> replies) {
        this.replies = new ArrayList<>(List.copyOf(replies));
    }

    @Override
    public TransmissionResolution lookup(String centreId, String referralId, String submissionId) {
        var it = replies.iterator();
        while (it.hasNext()) {
            TransmissionResolution reply = it.next();
            if (reply.centreId().equals(centreId) && reply.referralId().equals(referralId)
                    && reply.submissionId().equals(submissionId)) {
                it.remove();
                return reply;
            }
        }
        return null;
    }
}
