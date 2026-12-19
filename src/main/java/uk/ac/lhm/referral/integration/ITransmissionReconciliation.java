package uk.ac.lhm.referral.integration;

import uk.ac.lhm.referral.domain.TransmissionResolution;

/** Query the designated destination without issuing another transmission. */
public interface ITransmissionReconciliation {
    TransmissionResolution lookup(String centreId, String referralId, String submissionId);
}
