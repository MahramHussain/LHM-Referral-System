package uk.ac.lhm.referral.service;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.data.SyntheticData.Reply;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;

import static org.junit.jupiter.api.Assertions.*;

class ReferralSubmissionTest extends WorkflowFixture {
    @ParameterizedTest
    @CsvSource({"MC-WEB,false", "MC-WEB,true", "MC-LEGACY,false", "MC-LEGACY,true"})
    void routesOnceAndRecordsTheExactResult(String centre, boolean specialist) {
        var service = session(owner);
        String id = ready(service, centre, specialist);
        records = new SyntheticData().documents();
        TransmissionReceipt result = service.submitReferral(id);
        assertSame(returned.get(0), result);
        assertTrue(result.isSuccessful());
        assertEquals(1, result.attemptNo());
        assertSame(result, service.getReferralSnapshot(id).receipts().get(0));
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertThrows(ReferralWorkflowException.class, () -> service.reviewMedicalHistory("P001"));
        assertFalse(service.removeDocument(id, "D001"));
        assertFalse(service.setReferralReason(id, "Change"));
        assertEquals(List.of(centre + "/S001"), calls);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "owner", "sharing", "title", "timestamp", "expired", "snapshot"})
    void changedEvidenceClearsPreparationAndDoesNotConsumeAnAttempt(String change) {
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        MedicalDocument first = records.get(0);
        assertTrue(service.attachDocument(id, "D008"));
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        MedicalDocument original = records.get(records.size() - 1);
        var time = original.lastVerified();
        MedicalDocument changed = new MedicalDocument("D008",
                change.equals("title") ? "Replacement" : original.title(),
                data.patient(change.equals("owner") ? "P002" : "P001"), !change.equals("sharing"),
                change.equals("timestamp") ? time.plusSeconds(1) :
                        change.equals("expired") ? time.minusNanos(1) : time, data.clock());
        records = change.equals("missing") ? List.of(first) :
                List.of(first, change.equals("snapshot") ? changed.snapshot() : changed);
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        Referral state = service.getReferralSnapshot(id);
        assertEquals(ReferralStatus.DRAFT, state.status());
        assertNull(state.referralPackage().preparedAt());
        assertTrue(state.receipts().isEmpty());
        assertTrue(calls.isEmpty());
        assertTrue(service.removeDocument(id, "D008"));
        records = data.documents();
        assertTrue(service.attachDocument(id, "D008"));
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        assertEquals(1, service.submitReferral(id).attemptNo());
        assertEquals(List.of("MC-WEB/S001"), calls);
    }

    @Test
    void unvalidatedForeignAndRevokedRequestsCannotDispatch() {
        var service = session(owner);
        String id = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        service.reviewMedicalHistory("P001");
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertTrue(service.setReferralReason(id, "Synthetic"));
        assertTrue(service.attachDocument(id, "D001"));
        assertTrue(service.preparePackage(id));
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertTrue(service.validateReferral(id));
        assertThrows(ReferralWorkflowException.class, () -> session(other).submitReferral(id));
        permitted = false;
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        permitted = true;
        assertTrue(calls.isEmpty());
        assertTrue(service.getReferralSnapshot(id).receipts().isEmpty());
        assertEquals(2, documentRequests); // History review and attachment only.
    }

    @Test
    void rejectsChangedDestinationAndMissingOrWrongRoutes() {
        var centre = new AtomicReference<>(data.centre("MC-WEB"));
        registry = new ReferralRegistry(data.clock(), data::patient, ignored -> centre.get());
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        centre.set(data.centre("MC-LEGACY"));
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        centre.set(data.centre("MC-WEB"));
        routes.remove(DeliveryMode.WEB_SERVICE);
        assertThrows(ReferralWorkflowException.class, () -> session(owner).submitReferral(id));
        routes.put(DeliveryMode.WEB_SERVICE, routes.get(DeliveryMode.LEGACY));
        assertThrows(ReferralWorkflowException.class, () -> session(owner).submitReferral(id));
        assertTrue(calls.isEmpty());
        assertTrue(service.getReferralSnapshot(id).receipts().isEmpty());
        assertEquals("S001", service.submitReferral(id).submissionId());
    }

    @Test
    void revalidatedFailureRetriesOnceAndRetainsTheOriginalReceipt() {
        SyntheticData script = new SyntheticData(data.clock(), List.of(Reply.REJECT, Reply.ACK), List.of(Reply.ACK));
        registry = new ReferralRegistry(data.clock(), data::patient, script::centre);
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        TransmissionReceipt first = service.submitReferral(id);
        assertEquals(TransmissionOutcome.FAILED, first.outcome());
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertEquals(1, calls.size());
        assertTrue(service.setReferralReason(id, "Updated reason"));
        assertEquals(TransmissionOutcome.FAILED, service.getReferralSnapshot(id).effectiveOutcome());
        assertFalse(service.validateReferral(id));
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        TransmissionReceipt second = service.submitReferral(id);
        assertEquals(2, second.attemptNo());
        assertTrue(second.isSuccessful());
        assertEquals(List.of(first, second), service.getReferralSnapshot(id).receipts());
        var another = session(owner);
        String next = ready(another, "MC-LEGACY", true);
        assertEquals(1, another.submitReferral(next).attemptNo());
        assertEquals(List.of("MC-WEB/S001", "MC-WEB/S002", "MC-LEGACY/S003"), calls);
    }
}
