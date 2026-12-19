package uk.ac.lhm.referral.domain;

import java.util.List;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.data.SyntheticData;

import static org.junit.jupiter.api.Assertions.*;
import static uk.ac.lhm.referral.domain.TransmissionOutcome.*;

class ReferralResolutionTest {
    @Test
    void resolutionMustMatchTheLatestUncertaintyAndCannotBeReplaced() {
        SyntheticData data = new SyntheticData();
        MedicalCentre centre = data.centre("MC-WEB");
        Referral referral = new Referral("R001", data.patient("P001"), data.practitioner("PR001"),
                centre, data.clock());
        ReferralPackage pkg = new ReferralPackage("PKG", referral);
        referral.installPackage(pkg);
        referral.changeReason("Synthetic reason");
        pkg.addDocument(data.documents().get(0));
        assertTrue(pkg.prepare());
        assertTrue(referral.markValidated());
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(), (p, c, id) -> null));
        TransmissionResolution first = new TransmissionResolution("MC-WEB", "R001", "S001", FAILED);
        assertThrows(IllegalStateException.class, () -> referral.applyResolution(first));
        TransmissionReceipt original = pkg.transmitTo(centre, "S001");
        referral.recordReceipt(original);
        for (var invalid : List.of(
                new TransmissionResolution("MC-LEGACY", "R001", "S001", FAILED),
                new TransmissionResolution("MC-WEB", "R002", "S001", CONFIRMED),
                new TransmissionResolution("MC-WEB", "R001", "S002", FAILED),
                new TransmissionResolution("MC-WEB", "R001", "S001", UNKNOWN))) {
            assertThrows(IllegalArgumentException.class, () -> referral.applyResolution(invalid));
        }
        assertTrue(referral.resolutions().isEmpty());
        Referral frozen = referral.snapshot();
        referral.applyResolution(first);
        assertEquals(UNKNOWN, frozen.effectiveOutcome());
        assertThrows(IllegalStateException.class, () -> referral.applyResolution(first));
        assertTrue(referral.markValidated());
        TransmissionReceipt next = pkg.transmitTo(centre, "S002");
        referral.recordReceipt(next);
        assertEquals(UNKNOWN, referral.effectiveOutcome());
        assertThrows(IllegalArgumentException.class, () -> referral.applyResolution(first));
        TransmissionResolution second = new TransmissionResolution("MC-WEB", "R001", "S002", CONFIRMED);
        referral.applyResolution(second);
        assertThrows(IllegalStateException.class, () -> referral.applyResolution(
                new TransmissionResolution("MC-WEB", "R001", "S002", FAILED)));
        assertEquals(List.of(first, second), referral.snapshot().resolutions());
        assertEquals(List.of(original, next), referral.receipts());
        assertEquals(CONFIRMED, referral.effectiveOutcome());
        assertThrows(IllegalStateException.class, () -> referral.changeReason("Edit"));
    }
}
