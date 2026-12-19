package uk.ac.lhm.referral.service;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.data.SyntheticData.Reply;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;
import uk.ac.lhm.referral.domain.TransmissionResolution;
import uk.ac.lhm.referral.integration.SimulatedTransmissionReconciliation;

import static org.junit.jupiter.api.Assertions.*;
import static uk.ac.lhm.referral.domain.TransmissionOutcome.*;

class ReferralReconciliationTest extends WorkflowFixture {
    ReferralReconciliationTest() {
        SyntheticData script = new SyntheticData(data.clock(), List.of(Reply.TIMEOUT, Reply.ACK), List.of());
        registry = new ReferralRegistry(data.clock(), data::patient, script::centre);
    }

    @Test
    void unresolvedThenNonDeliveryAllowsOneRevalidatedRetry() {
        var evidence = new TransmissionResolution("MC-WEB", "R001", "S001", FAILED);
        resolver = new SimulatedTransmissionReconciliation(List.of(
                new TransmissionResolution("MC-WEB", "R001", "S001", UNKNOWN), evidence));
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        TransmissionReceipt original = service.submitReferral(id);
        assertEquals(UNKNOWN, original.outcome());
        assertTrue(messages.get(messages.size() - 1).contains("Reconcile"));
        assertEquals(UNKNOWN, service.reconcileReferral(id, "S001"));
        assertTrue(service.getReferralSnapshot(id).resolutions().isEmpty());
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertFalse(service.validateReferral(id));
        assertFalse(service.removeDocument(id, "D001"));
        assertThrows(ReferralWorkflowException.class, () -> service.reviewMedicalHistory("P001"));
        assertEquals(FAILED, service.reconcileReferral(id, "S001"));
        Referral resolved = service.getReferralSnapshot(id);
        assertEquals(ReferralStatus.FAILED, resolved.status());
        assertEquals(FAILED, resolved.effectiveOutcome());
        assertEquals(List.of(evidence), resolved.resolutions());
        assertThrows(UnsupportedOperationException.class, () -> resolved.resolutions().clear());
        assertThrows(IllegalStateException.class, () -> resolved.applyResolution(evidence));
        assertEquals(List.of(original), resolved.receipts());
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertTrue(service.validateReferral(id));
        TransmissionReceipt next = service.submitReferral(id);
        assertEquals(2, next.attemptNo());
        assertEquals(CONFIRMED, next.outcome());
        assertEquals(FAILED, service.reconcileReferral(id, "S001"));
        assertEquals(CONFIRMED, service.getReferralSnapshot(id).effectiveOutcome());
        assertEquals(List.of(original, next), service.getReferralSnapshot(id).receipts());
        assertEquals(UNKNOWN, original.outcome());
        assertEquals(List.of("MC-WEB/S001", "MC-WEB/S002"), calls);
    }

    @Test
    void confirmationIsIdempotentAndOnlyOwnerMayQueryLatestUncertainty() {
        AtomicInteger queries = new AtomicInteger();
        resolver = (centre, referral, submission) -> new TransmissionResolution(centre, referral, submission,
                queries.incrementAndGet() == 1 ? CONFIRMED : FAILED);
        var service = session(owner);
        String id = ready(service, "MC-WEB", true);
        assertThrows(ReferralWorkflowException.class, () -> service.reconcileReferral(id, "S001"));
        TransmissionReceipt original = service.submitReferral(id);
        assertThrows(ReferralWorkflowException.class, () -> session(other).reconcileReferral(id, "S001"));
        assertThrows(ReferralWorkflowException.class, () -> service.reconcileReferral(id, "wrong"));
        permitted = false;
        assertThrows(ReferralWorkflowException.class, () -> service.reconcileReferral(id, "S001"));
        permitted = true;
        assertEquals(0, queries.get());
        assertEquals(CONFIRMED, service.reconcileReferral(id, "S001"));
        var reportsAfterDecision = List.copyOf(messages);
        var decisions = service.getReferralSnapshot(id).resolutions();
        assertEquals(1, decisions.size());
        assertEquals(CONFIRMED, service.reconcileReferral(id, "S001"));
        assertEquals(reportsAfterDecision, messages);
        assertEquals(1, queries.get());
        Referral state = service.getReferralSnapshot(id);
        assertEquals(decisions, state.resolutions());
        assertEquals(CONFIRMED, state.effectiveOutcome());
        assertEquals(ReferralStatus.CONFIRMED, state.status());
        assertEquals(List.of(original), state.receipts());
        assertFalse(original.isSuccessful());
        assertFalse(service.preparePackage(id));
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        assertEquals(1, calls.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"centre", "referral", "submission", "missing", "unavailable"})
    void unreliableEvidenceNeverUnlocksRetry(String mismatch) {
        resolver = (centre, referral, submission) -> switch (mismatch) {
            case "centre" -> new TransmissionResolution("MC-LEGACY", referral, submission, FAILED);
            case "referral" -> new TransmissionResolution(centre, "R002", submission, FAILED);
            case "submission" -> new TransmissionResolution(centre, referral, "S002", FAILED);
            case "missing" -> null;
            default -> throw new IllegalStateException("Simulated unavailable centre");
        };
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        TransmissionReceipt original = service.submitReferral(id);
        assertEquals(UNKNOWN, service.reconcileReferral(id, original.submissionId()));
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));
        Referral state = service.getReferralSnapshot(id);
        assertEquals(UNKNOWN, state.effectiveOutcome());
        assertTrue(state.resolutions().isEmpty());
        assertEquals(List.of(original), state.receipts());
        assertEquals(1, calls.size());
    }
}
