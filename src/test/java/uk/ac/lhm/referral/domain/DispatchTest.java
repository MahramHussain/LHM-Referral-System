package uk.ac.lhm.referral.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DispatchTest {
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private int receiverCalls;
    private int gatewayCalls;
    private BiPredicate<ReferralPackage, String> receiver = (p, id) -> true;
    private final MedicalCentre centre = new MedicalCentre("MC", "Synthetic centre", DeliveryMode.LEGACY,
            (p, id) -> {
                receiverCalls++;
                return receiver.test(p, id);
            });
    private final Patient patient = new Patient("P001", "Synthetic patient", true);
    private final Referral referral = new Referral("R001", patient,
            new Practitioner("PR001", "Synthetic practitioner", true), centre, CLOCK);
    private final ReferralPackage pkg = new ReferralPackage("PKG001", referral);

    private TransmissionReceipt send(IReferralExchange exchange) {
        prepareDispatch(exchange);
        return pkg.transmitTo(centre, "S001");
    }

    private void prepareDispatch(IReferralExchange exchange) {
        referral.installPackage(pkg);
        referral.changeReason("Synthetic reason");
        pkg.addDocument(new MedicalDocument("D001", "Synthetic report", patient, true, NOW, CLOCK));
        assertTrue(pkg.prepare());
        assertTrue(referral.markValidated());
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(), (p, destination, id) -> {
            gatewayCalls++;
            return exchange.transmit(p, destination, id);
        }));
    }

    @Test
    void paddedSubmissionIdCannotBeSilentlyRewritten() {
        assertRejectedBeforeDispatch(" S001 ");
    }

    @Test
    void controlOnlySubmissionIdCannotLeavePendingDispatch() {
        assertRejectedBeforeDispatch("\0");
    }

    private void assertRejectedBeforeDispatch(String invalidId) {
        prepareDispatch((p, destination, id) -> {
            assertTrue(destination.receivePackage(p, id));
            return p.createReceipt(id, TransmissionOutcome.CONFIRMED);
        });
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> pkg.transmitTo(centre, invalidId)),
                () -> assertEquals(0, gatewayCalls),
                () -> assertEquals(0, receiverCalls),
                () -> assertTrue(referral.receipts().isEmpty()),
                () -> assertEquals(ReferralStatus.VALIDATED, referral.status()),
                () -> assertEquals(NOW, pkg.preparedAt()));

        TransmissionReceipt first = pkg.transmitTo(centre, "S001");
        referral.recordReceipt(first);
        assertEquals("S001", first.submissionId());
        assertEquals(1, first.attemptNo());
        assertEquals(List.of(first), referral.receipts());
        assertEquals(1, gatewayCalls);
        assertEquals(1, receiverCalls);
    }

    @Test
    void receiverCanRunOnlyOnceEvenDuringItsOwnCallback() {
        receiver = (p, id) -> {
            if (receiverCalls == 1) {
                assertThrows(IllegalStateException.class, () -> centre.receivePackage(p, id));
            }
            return true;
        };
        TransmissionReceipt result = send((p, destination, id) -> {
            assertThrows(IllegalArgumentException.class, () -> destination.receivePackage(p, "S999"));
            assertTrue(destination.receivePackage(p, id));
            assertThrows(IllegalStateException.class, () -> destination.receivePackage(p, id));
            return p.createReceipt(id, TransmissionOutcome.CONFIRMED);
        });
        assertThrows(IllegalStateException.class, () -> centre.receivePackage(pkg, "S001"));
        referral.recordReceipt(result);
        assertEquals(1, gatewayCalls);
        assertEquals(1, receiverCalls);
        assertEquals(List.of(result), referral.receipts());
        assertTrue(result.isSuccessful());
    }

    @Test
    void cannotSubstituteAnEarlierCandidateOrCreateAnotherAfterReturn() {
        TransmissionReceipt[] competing = new TransmissionReceipt[1];
        TransmissionReceipt result = send((p, destination, id) -> {
            competing[0] = p.createReceipt(id, TransmissionOutcome.FAILED);
            assertTrue(destination.receivePackage(p, id));
            return p.createReceipt(id, TransmissionOutcome.CONFIRMED);
        });
        assertTrue(result.isSuccessful());
        assertThrows(IllegalArgumentException.class, () -> referral.recordReceipt(competing[0]));
        assertThrows(IllegalStateException.class, () -> pkg.createReceipt("S001", TransmissionOutcome.FAILED));
        assertTrue(referral.receipts().isEmpty());
        referral.recordReceipt(result);
        assertEquals(List.of(result), referral.receipts());
        assertEquals(TransmissionOutcome.CONFIRMED, referral.effectiveOutcome());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S002"));
        assertEquals(1, gatewayCalls);
    }

    @Test
    void exchangeCannotAppendBeforeReturningOrReceiveAfterReturning() {
        TransmissionReceipt result = send((p, destination, id) -> {
            TransmissionReceipt candidate = p.createReceipt(id, TransmissionOutcome.FAILED);
            assertThrows(IllegalStateException.class, () -> referral.recordReceipt(candidate));
            return candidate;
        });
        assertThrows(IllegalStateException.class, () -> centre.receivePackage(pkg, "S001"));
        assertEquals(0, receiverCalls);
        referral.recordReceipt(result);
        assertEquals(TransmissionOutcome.FAILED, referral.effectiveOutcome());
    }

    @Test
    void lostReplyAfterReceptionIsUnknown() {
        TransmissionReceipt result = send((p, destination, id) -> {
            assertTrue(destination.receivePackage(p, id));
            throw new IllegalStateException("Simulated lost reply");
        });
        assertEquals(1, receiverCalls);
        assertUnknownAndLocked(result);
    }

    @Test
    void missingGatewayResultIsUnknown() {
        assertUnknownAndLocked(send((p, destination, id) -> null));
        assertEquals(0, receiverCalls);
    }

    @Test
    void foreignGatewayResultCannotDetermineTheOutcome() {
        TransmissionReceipt foreign = new TransmissionReceipt(new Object(), "S001", 1, NOW,
                TransmissionOutcome.FAILED);
        TransmissionReceipt result = send((p, destination, id) -> foreign);
        assertThrows(IllegalArgumentException.class, () -> referral.recordReceipt(foreign));
        assertUnknownAndLocked(result);
    }

    @Test
    void anotherReservationCannotDisplaceAPendingResult() {
        TransmissionReceipt result = send((p, destination, id) -> p.createReceipt(id, TransmissionOutcome.UNKNOWN));
        assertThrows(IllegalStateException.class, () -> referral.beginDispatch("S002"));
        assertThrows(IllegalStateException.class, () -> referral.snapshot().beginDispatch("S002"));
        referral.recordReceipt(result);
        assertEquals(List.of(result), referral.receipts());
    }

    @Test
    void confirmationRequiresTechnicalAcknowledgement() {
        assertUnknownAndLocked(send((p, destination, id) -> p.createReceipt(id, TransmissionOutcome.CONFIRMED)));
        assertEquals(0, receiverCalls);
    }

    @Test
    void failureContradictingAcknowledgementCannotUnlockRetry() {
        assertUnknownAndLocked(send((p, destination, id) -> {
            assertTrue(destination.receivePackage(p, id));
            return p.createReceipt(id, TransmissionOutcome.FAILED);
        }));
    }

    @Test
    void receiverExceptionCannotBeReclassifiedAsDefiniteFailure() {
        receiver = (p, id) -> { throw new IllegalStateException("Simulated timeout"); };
        assertUnknownAndLocked(send((p, destination, id) -> {
            assertThrows(IllegalStateException.class, () -> destination.receivePackage(p, id));
            return p.createReceipt(id, TransmissionOutcome.FAILED);
        }));
        assertEquals(1, receiverCalls);
    }

    private void assertUnknownAndLocked(TransmissionReceipt result) {
        assertEquals("S001", result.submissionId());
        assertEquals(1, result.attemptNo());
        assertEquals(NOW, result.sentAt());
        assertEquals(TransmissionOutcome.UNKNOWN, result.outcome());
        assertFalse(result.isSuccessful());
        assertTrue(referral.receipts().isEmpty());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S002"));
        referral.recordReceipt(result);
        assertEquals(ReferralStatus.UNKNOWN, referral.status());
        assertEquals(TransmissionOutcome.UNKNOWN, referral.effectiveOutcome());
        assertThrows(IllegalStateException.class, () -> referral.recordReceipt(result));
        assertThrows(IllegalStateException.class, () -> referral.changeReason("Correction"));
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S002"));
        assertEquals(List.of(result), referral.receipts());
        assertEquals(1, gatewayCalls);
    }
}
