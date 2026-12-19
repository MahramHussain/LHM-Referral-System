package uk.ac.lhm.referral.service;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.data.SyntheticData.Reply;
import uk.ac.lhm.referral.domain.Patient;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;
import uk.ac.lhm.referral.domain.TransmissionResolution;
import uk.ac.lhm.referral.integration.SimulatedPatientNotification;
import uk.ac.lhm.referral.integration.SimulatedTransmissionReconciliation;

import static org.junit.jupiter.api.Assertions.*;

class ReferralWorkflowTest extends WorkflowFixture {
    @Test
    void practitionerCorrectsRejectionsThenCompletesTheMainFlow() {
        notification = new SimulatedPatientNotification(data::patient, List.of(true));
        var service = session(owner);
        IReferralService api = service;
        assertThrows(ReferralWorkflowException.class, () -> api.initiateReferral("P001", "PR001", "missing"));
        Referral draft = api.initiateReferral("P001", "PR001", "MC-WEB");
        String id = draft.referralId();
        var history = api.reviewMedicalHistory("P001");
        assertFalse(api.attachDocument(id, "D004"));
        assertFalse(api.preparePackage(id));
        assertTrue(api.attachDocument(id, history.get(0).documentId()));
        assertTrue(api.preparePackage(id));
        assertFalse(api.validateReferral(id));
        assertTrue(calls.isEmpty());
        assertTrue(service.setReferralReason(id, "Synthetic reason"));
        assertTrue(api.preparePackage(id));
        assertTrue(api.validateReferral(id));
        var before = service.getReferralSnapshot(id);
        assertEquals(ReferralStatus.VALIDATED, before.status());
        TransmissionReceipt receipt = api.submitReferral(id);
        assertTrue(receipt.isSuccessful());
        assertSame(receipt, service.getReferralSnapshot(id).receipts().get(0));
        assertTrue(before.receipts().isEmpty());
        assertTrue(data.patient("P001").hasReceivedNotification(id));
        assertFalse(api.notifyPatient(id));
        assertEquals(List.of("MC-WEB/S001"), calls);
    }

    @Test
    void failureThenTimeoutThenReconciliationKeepsEachAttemptSeparate() {
        var script = new SyntheticData(data.clock(), List.of(), List.of(Reply.REJECT, Reply.TIMEOUT));
        registry = new ReferralRegistry(data.clock(), data::patient, script::centre);
        resolver = new SimulatedTransmissionReconciliation(List.of(
                new TransmissionResolution("MC-LEGACY", "R001", "S002", TransmissionOutcome.CONFIRMED)));
        notification = new SimulatedPatientNotification(data::patient, List.of(false, true));
        var service = session(owner);
        String id = ready(service, "MC-LEGACY", true);
        var first = service.submitReferral(id);
        assertEquals(TransmissionOutcome.FAILED, first.outcome());
        assertTrue(service.validateReferral(id));
        var second = service.submitReferral(id);
        assertEquals(TransmissionOutcome.UNKNOWN, second.outcome());
        assertThrows(ReferralWorkflowException.class, () -> service.reconcileReferral(id, first.submissionId()));
        assertFalse(service.attachDocument(id, "D008"));
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertEquals(TransmissionOutcome.CONFIRMED, service.reconcileReferral(id, second.submissionId()));
        assertFalse(data.patient("P001").hasReceivedNotification(id));
        assertTrue(service.notifyPatient(id));
        assertTrue(data.patient("P001").hasReceivedNotification(id));
        assertEquals(List.of(first, second), service.getReferralSnapshot(id).receipts());
        assertEquals(List.of("MC-LEGACY/S001", "MC-LEGACY/S002"), calls);
    }

    @Test
    void multipleWorkflowsDoNotGrantAccessToAnotherPatientOrPractitioner() {
        var service = session(owner);
        String first = ready(service, "MC-WEB", false);
        service.initiateReferral("P001", "PR001", "MC-LEGACY");
        service.submitReferral(first);
        assertFalse(service.reviewMedicalHistory("P001").isEmpty());
        assertThrows(ReferralWorkflowException.class, () -> session(other).reviewMedicalHistory("P001"));
        assertThrows(ReferralWorkflowException.class, () -> service.reviewMedicalHistory("P002"));
    }

    @Test
    void unavailableAccessCheckIsSafeOnBothSidesOfDispatch() {
        AtomicBoolean unavailable = new AtomicBoolean();
        var service = new ReferralManagementSystem(registry, owner, (pr, patient) -> {
            if (unavailable.get()) {
                throw new IllegalStateException("Internal access provider detail");
            }
            return true;
        }, documents, routes, resolver, (patient, id) -> fail("Must check authority again"),
                message -> unavailable.set(true));
        String id = ready(service, "MC-WEB", false);
        unavailable.set(true);
        var rejection = assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertFalse(rejection.getMessage().contains("Internal"));
        assertFalse(service.notifyPatient(id));
        assertTrue(calls.isEmpty());
        unavailable.set(false);
        var receipt = service.submitReferral(id);
        assertTrue(receipt.isSuccessful());
        unavailable.set(false);
        assertEquals(List.of(receipt), service.getReferralSnapshot(id).receipts());
        assertEquals(List.of("MC-WEB/S001"), calls);
    }

    @Test
    void currentRecipientPreferenceIsCheckedAgainAfterInitiation() {
        var patient = new java.util.concurrent.atomic.AtomicReference<>(data.patient("P001"));
        registry = new ReferralRegistry(data.clock(), ignored -> patient.get(), data::centre);
        notification = (p, id) -> fail("Preference withdrawn");
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        patient.set(new Patient("P001", "Updated synthetic patient", false));
        assertTrue(service.submitReferral(id).isSuccessful());
        assertFalse(service.notifyPatient(id));
        assertEquals(1, calls.size());
    }
}
