package uk.ac.lhm.referral.service;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.data.SyntheticData.Reply;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;
import uk.ac.lhm.referral.domain.TransmissionResolution;
import uk.ac.lhm.referral.integration.SimulatedPatientNotification;

import static org.junit.jupiter.api.Assertions.*;

class ReferralNotificationTest extends WorkflowFixture {
    private final List<String> deliveries = new ArrayList<>();

    @Test
    void recordsThenReportsThenNotifiesAndSuppressesDuplicatesAcrossSessions() {
        diagnostics = message -> {
            assertEquals(1, registry.find("R001").receipts().size());
            messages.add(message);
        };
        notification = (patient, id) -> {
            assertTrue(messages.get(0).contains("Technical"));
            assertSame(returned.get(0), registry.find(id).receipts().get(0));
            deliveries.add(patient + "/" + id);
            return true;
        };
        var service = session(owner);
        String id = ready(service, "MC-WEB", true);
        IReferralService api = service;
        TransmissionReceipt receipt = api.submitReferral(id);
        assertFalse(api.notifyPatient(id));
        assertFalse(session(owner).notifyPatient(id));
        assertFalse(session(other).notifyPatient(id));
        assertEquals(List.of("P001/R001"), deliveries);
        assertEquals(List.of(receipt), service.getReferralSnapshot(id).receipts());
    }

    @Test
    void definiteNotificationFailureAllowsIndependentRetry() {
        notification = new SimulatedPatientNotification(data::patient, List.of(false, true));
        var service = session(owner);
        String id = ready(service, "MC-LEGACY", false);
        assertFalse(service.notifyPatient(id));
        TransmissionReceipt receipt = service.submitReferral(id);
        assertTrue(receipt.isSuccessful());
        assertFalse(data.patient("P001").hasReceivedNotification(id));
        permitted = false;
        assertFalse(service.notifyPatient(id));
        permitted = true;
        assertTrue(service.notifyPatient(id));
        assertTrue(data.patient("P001").hasReceivedNotification(id));
        assertFalse(service.notifyPatient(id));
        assertEquals(List.of(receipt), service.getReferralSnapshot(id).receipts());
        assertEquals(1, calls.size());
    }

    @Test
    void disabledPreferenceSkipsDelivery() {
        notification = (patient, id) -> fail("Disabled recipient");
        var service = session(owner);
        String id = service.initiateReferral("P002", "PR001", "MC-WEB").referralId();
        service.reviewMedicalHistory("P002");
        assertTrue(service.setReferralReason(id, "Synthetic reason"));
        assertTrue(service.attachDocument(id, "D002"));
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        assertTrue(service.submitReferral(id).isSuccessful());
        assertFalse(service.notifyPatient(id));
        assertEquals(ReferralStatus.CONFIRMED, service.getReferralSnapshot(id).status());
    }

    @ParameterizedTest
    @EnumSource(value = Reply.class, names = {"REJECT", "TIMEOUT"})
    void noNotificationUntilEffectiveConfirmation(Reply reply) {
        var script = new SyntheticData(data.clock(), List.of(reply), List.of());
        registry = new ReferralRegistry(data.clock(), data::patient, script::centre);
        notification = (patient, id) -> deliveries.add(id);
        resolver = (centre, id, submission) -> new TransmissionResolution(
                centre, id, submission, TransmissionOutcome.CONFIRMED);
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        TransmissionReceipt receipt = service.submitReferral(id);
        assertFalse(service.notifyPatient(id));
        assertTrue(deliveries.isEmpty());
        if (reply == Reply.TIMEOUT) {
            assertEquals(TransmissionOutcome.CONFIRMED, service.reconcileReferral(id, receipt.submissionId()));
            assertEquals(TransmissionOutcome.CONFIRMED, service.reconcileReferral(id, receipt.submissionId()));
            assertEquals(List.of(id), deliveries);
            assertFalse(receipt.isSuccessful());
        }
        assertEquals(List.of(receipt), service.getReferralSnapshot(id).receipts());
    }

    @Test
    void reportingAndNotificationExceptionsCannotHideConfirmedReceipt() {
        diagnostics = message -> { throw new IllegalStateException("Simulated reporting failure"); };
        notification = (patient, id) -> { throw new IllegalStateException("Simulated provider failure"); };
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        TransmissionReceipt receipt = service.submitReferral(id);
        assertTrue(receipt.isSuccessful());
        assertEquals(List.of(receipt), service.getReferralSnapshot(id).receipts());
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertEquals(1, calls.size());
    }
}
