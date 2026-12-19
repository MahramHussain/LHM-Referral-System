package uk.ac.lhm.referral.service;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalCentre;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.ModeSpecificExchange;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralPackage;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.TransmissionReceipt;
import uk.ac.lhm.referral.integration.IClinicalDocumentAccess;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowBoundaryTest extends WorkflowFixture {
    @Test
    void explainsVisibleEvidenceProblemsWithoutDisclosingHiddenRecords() {
        var service = session(owner);
        String id = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        service.reviewMedicalHistory("P001");
        for (String doc : List.of("D002", "D005", "D003", "D004")) {
            assertFalse(service.attachDocument(id, doc));
        }
        assertEquals(messages.get(0), messages.get(1));
        assertTrue(messages.get(2).contains("current"));
        assertTrue(messages.get(3).contains("sharing"));
        assertTrue(service.attachDocument(id, "D001"));
        assertFalse(service.attachDocument(id, "D001"));
        assertTrue(messages.get(4).contains("already"));
        assertEquals(1, service.getReferralSnapshot(id).referralPackage().documents().size());
    }

    @Test
    void centreLookupFailureUsesSafeRejectionAndPreservesReadiness() {
        AtomicBoolean available = new AtomicBoolean(true);
        registry = new ReferralRegistry(data.clock(), data::patient, id -> {
            if (!available.get()) {
                throw new IllegalStateException("Internal directory failure");
            }
            return data.centre(id);
        });
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        available.set(false);
        assertThrows(ReferralWorkflowException.class, () -> service.initiateReferral("P001", "PR001", "MC-WEB"));
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertTrue(calls.isEmpty());
        assertEquals(ReferralStatus.VALIDATED, service.getReferralSnapshot(id).status());
        available.set(true);
        assertEquals("S001", service.submitReferral(id).submissionId());
    }

    @Test
    void failedGatewayConfigurationQueryCreatesNoAttempt() {
        routes.put(DeliveryMode.WEB_SERVICE, new ModeSpecificExchange() {
            public DeliveryMode deliveryMode() {
                throw new IllegalStateException("Simulated configuration failure");
            }
            public TransmissionReceipt transmit(ReferralPackage pkg, MedicalCentre centre, String id) {
                return fail("No route, no dispatch");
            }
        });
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertTrue(service.getReferralSnapshot(id).receipts().isEmpty());
    }

    @Test
    void ineligibleRefreshIsRejectedEvenWhenTheRecordItselfStillLooksValid() {
        String id = ready(session(owner), "MC-WEB", false);
        documents = (pr, patient) -> new IClinicalDocumentAccess() {
            public List<MedicalDocument> fetchHistory(String patientId) { return List.of(); }
            public MedicalDocument fetchDocument(String documentId) { return records.get(0); }
            public boolean verifyEligibility(String doc, String patientId, String practitionerId) { return false; }
        };
        var service = session(owner);
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertTrue(calls.isEmpty());
        Referral state = service.getReferralSnapshot(id);
        assertNull(state.referralPackage().preparedAt());
        assertTrue(state.receipts().isEmpty());
    }

    @Test
    void uncertainNotificationDoesNotRepeatEvenIfTheProviderAlreadyDelivered() {
        notification = (patient, id) -> {
            assertFalse(data.patient(patient).hasReceivedNotification(id));
            data.patient(patient).receiveNotification(id);
            throw new IllegalStateException("Reply lost");
        };
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        var receipt = service.submitReferral(id);
        assertFalse(session(owner).notifyPatient(id));
        assertTrue(receipt.isSuccessful());
        assertEquals(1, calls.size());
    }
}
