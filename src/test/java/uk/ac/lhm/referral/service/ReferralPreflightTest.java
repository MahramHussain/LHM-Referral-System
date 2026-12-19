package uk.ac.lhm.referral.service;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalCentre;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.ModeSpecificExchange;
import uk.ac.lhm.referral.domain.ReferralPackage;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.TransmissionReceipt;
import uk.ac.lhm.referral.integration.IClinicalDocumentAccess;

import static org.junit.jupiter.api.Assertions.*;

class ReferralPreflightTest extends WorkflowFixture {
    @Test
    void skippedReviewCannotReachAttachmentOrTransmission() {
        var service = session(owner);
        String id = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        assertTrue(service.setReferralReason(id, "Synthetic reason"));
        assertFalse(service.attachDocument(id, "D001"));
        assertTrue(messages.get(0).contains("history"));
        assertEquals(0, documentRequests);
        assertFalse(service.preparePackage(id));
        assertFalse(service.validateReferral(id));
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        var draft = service.getReferralSnapshot(id);
        assertTrue(draft.referralPackage().documents().isEmpty());
        assertTrue(draft.receipts().isEmpty());
        assertEquals(ReferralStatus.DRAFT, draft.status());
        assertTrue(calls.isEmpty());
        service.reviewMedicalHistory("P001");
        assertTrue(service.attachDocument(id, "D001"));
    }

    @Test
    void reviewCoversExistingOwnedWorkflowsOnly() {
        var service = session(owner);
        var second = session(other);
        String first = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        String specialist = service.initiateSpecialistReferral("P001", "PR001", "MC-LEGACY", "Test").referralId();
        String unrelated = service.initiateReferral("P002", "PR001", "MC-WEB").referralId();
        String foreign = second.initiateReferral("P001", "PR003", "MC-WEB").referralId();
        service.reviewMedicalHistory("P001");
        String later = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        assertTrue(service.attachDocument(first, "D001"));
        assertTrue(session(owner).attachDocument(specialist, "D001"));
        assertFalse(service.attachDocument(later, "D001"));
        assertFalse(service.attachDocument(unrelated, "D002"));
        assertFalse(second.attachDocument(foreign, "D001"));
        service.reviewMedicalHistory("P001");
        assertTrue(service.attachDocument(later, "D001"));
        second.reviewMedicalHistory("P001");
        assertTrue(second.attachDocument(foreign, "D001"));
    }

    @Test
    void deniedOrFailedReviewGrantsNothing() {
        var service = session(owner);
        String id = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        permitted = false;
        assertThrows(ReferralWorkflowException.class, () -> service.reviewMedicalHistory("P001"));
        permitted = true;
        assertFalse(service.attachDocument(id, "D001"));
        documents = (pr, patient) -> { throw new IllegalStateException("Unavailable"); };
        assertThrows(ReferralWorkflowException.class, () -> session(owner).reviewMedicalHistory("P001"));
        assertFalse(service.attachDocument(id, "D001"));
        assertEquals(0, documentRequests);
        records = List.of();
        assertTrue(service.reviewMedicalHistory("P001").isEmpty());
        records = data.documents();
        assertTrue(service.attachDocument(id, "D001"));
    }

    @Test
    void lateRouteRejectionLeavesFirstSubmissionIdAvailableAcrossSessions() {
        var correct = session(owner);
        String id = ready(correct, "MC-WEB", false);
        AtomicInteger checks = new AtomicInteger();
        routes.put(DeliveryMode.WEB_SERVICE, new ModeSpecificExchange() {
            public DeliveryMode deliveryMode() {
                return checks.incrementAndGet() == 1 ? DeliveryMode.WEB_SERVICE : DeliveryMode.LEGACY;
            }
            public TransmissionReceipt transmit(ReferralPackage pkg, MedicalCentre centre, String submissionId) {
                return fail("A rejected route must never transmit");
            }
        });
        assertThrows(ReferralWorkflowException.class, () -> session(owner).submitReferral(id));
        assertEquals(2, checks.get());
        assertTrue(correct.getReferralSnapshot(id).receipts().isEmpty());
        assertTrue(calls.isEmpty());
        var result = correct.submitReferral(id);
        assertEquals("S001", result.submissionId());
        assertEquals(1, result.attemptNo());
        assertEquals(List.of("MC-WEB/S001"), calls);
    }

    @Test
    void serviceRejectsSnapshotReturnedByAnOtherwisePermissiveProvider() {
        String id = ready(session(owner), "MC-WEB", false);
        MedicalDocument snapshot = records.get(0).snapshot();
        AtomicInteger fetches = new AtomicInteger();
        documents = (pr, patient) -> new IClinicalDocumentAccess() {
            public List<MedicalDocument> fetchHistory(String patientId) { return List.of(snapshot); }
            public MedicalDocument fetchDocument(String documentId) {
                assertEquals(snapshot.documentId(), documentId);
                fetches.incrementAndGet();
                return snapshot;
            }
            public boolean verifyEligibility(String doc, String patientId, String practitionerId) { return true; }
        };
        var service = session(owner);
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertEquals(1, fetches.get());
        assertTrue(calls.isEmpty());
        var state = service.getReferralSnapshot(id);
        assertTrue(state.receipts().isEmpty());
        assertNull(state.referralPackage().preparedAt());
        assertEquals(ReferralStatus.DRAFT, state.status());
    }
}
