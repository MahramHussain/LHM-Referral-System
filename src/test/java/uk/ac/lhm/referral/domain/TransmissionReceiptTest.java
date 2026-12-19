package uk.ac.lhm.referral.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TransmissionReceiptTest {
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final Patient patient = new Patient("P001", "Synthetic patient", true);
    private final Practitioner practitioner = new Practitioner("PR001", "Synthetic practitioner", true);
    private final MedicalCentre centre = new MedicalCentre("MC-WEB", "Synthetic centre", DeliveryMode.WEB_SERVICE,
            (pkg, id) -> "S002".equals(id));
    private final Referral referral = new Referral("R001", patient, practitioner, centre, CLOCK);

    @Test
    void recordsOnlyDispatchedReceiptsAndKeepsAttemptHistoryAfterCorrection() {
        ReferralPackage pkg = readyPackage(referral);
        AtomicInteger calls = new AtomicInteger();
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(), (p, destination, id) -> {
            calls.incrementAndGet();
            return p.createReceipt(id, destination.receivePackage(p, id)
                    ? TransmissionOutcome.CONFIRMED : TransmissionOutcome.FAILED);
        }));

        assertThrows(IllegalStateException.class, () -> pkg.createReceipt("S001", TransmissionOutcome.FAILED));
        TransmissionReceipt first = pkg.transmitTo(centre, "S001");
        assertTrue(referral.receipts().isEmpty());
        assertEquals(1, first.attemptNo());
        assertEquals("S001", first.submissionId());
        assertEquals(NOW, first.sentAt());
        assertFalse(first.isSuccessful());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S002"));
        assertEquals(1, calls.get());

        referral.recordReceipt(first);
        List<TransmissionReceipt> firstHistory = referral.receipts();
        assertEquals(TransmissionOutcome.FAILED, referral.effectiveOutcome());
        assertEquals(ReferralStatus.FAILED, referral.status());
        assertThrows(UnsupportedOperationException.class, firstHistory::clear);
        assertThrows(IllegalStateException.class, () -> referral.recordReceipt(first));

        referral.changeReason("Corrected synthetic reason");
        assertEquals(ReferralStatus.DRAFT, referral.readiness());
        assertEquals(TransmissionOutcome.FAILED, referral.effectiveOutcome());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S002"));
        assertFalse(referral.markValidated());
        assertTrue(pkg.prepare());
        assertTrue(referral.markValidated());
        assertThrows(IllegalArgumentException.class, () -> pkg.transmitTo(centre, "S001"));
        TransmissionReceipt second = pkg.transmitTo(centre, "S002");
        assertEquals(2, second.attemptNo());
        assertNotEquals(first.receiptId(), second.receiptId());
        assertTrue(second.isSuccessful());
        referral.recordReceipt(second);

        assertEquals(List.of(first), firstHistory);
        assertEquals(List.of(first, second), referral.receipts());
        assertEquals(TransmissionOutcome.FAILED, first.outcome());
        assertEquals(TransmissionOutcome.CONFIRMED, referral.effectiveOutcome());
        assertEquals(2, calls.get());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S003"));
        assertThrows(IllegalStateException.class, () -> pkg.removeDocument("D001"));
        assertEquals(2, calls.get());
    }

    @Test
    void unknownBlocksEditingAndFurtherDispatch() {
        ReferralPackage pkg = readyPackage(referral);
        AtomicInteger calls = new AtomicInteger();
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(), (p, destination, id) -> {
            calls.incrementAndGet();
            return p.createReceipt(id, TransmissionOutcome.UNKNOWN);
        }));
        TransmissionReceipt receipt = pkg.transmitTo(centre, "S001");
        referral.recordReceipt(receipt);

        assertFalse(receipt.isSuccessful());
        assertEquals(TransmissionOutcome.UNKNOWN, referral.effectiveOutcome());
        assertEquals(ReferralStatus.UNKNOWN, referral.status());
        assertThrows(IllegalStateException.class, () -> referral.changeReason("New reason"));
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S002"));
        assertEquals(List.of(receipt), referral.receipts());
        assertEquals(1, calls.get());
    }

    @Test
    void aReceiptFromAnotherAggregateCannotBeAppendedEvenWhenIdsMatch() {
        Referral second = new Referral("R001", patient, practitioner, centre, CLOCK);
        ReferralPackage pkg = readyPackage(referral);
        ReferralPackage otherPackage = readyPackage(second);
        IReferralExchange exchange = new ScriptedExchange(centre.deliveryMode(),
                (p, destination, id) -> p.createReceipt(id, TransmissionOutcome.FAILED));
        pkg.setGateway(exchange);
        otherPackage.setGateway(exchange);
        TransmissionReceipt first = pkg.transmitTo(centre, "S001");
        TransmissionReceipt other = otherPackage.transmitTo(centre, "S001");

        assertThrows(IllegalArgumentException.class, () -> referral.recordReceipt(other));
        assertTrue(referral.receipts().isEmpty());
        referral.recordReceipt(first);
        second.recordReceipt(other);
        assertEquals(List.of(first), referral.receipts());
        assertEquals(List.of(other), second.receipts());
        assertThrows(IllegalStateException.class, () -> referral.snapshot().recordReceipt(first));
    }

    @Test
    void rejectsMissingGatewayWrongDestinationAndWrongReceiptIdBeforeAppend() {
        ReferralPackage pkg = readyPackage(referral);
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S001"));
        AtomicInteger calls = new AtomicInteger();
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(), (p, destination, id) -> {
            calls.incrementAndGet();
            assertThrows(IllegalArgumentException.class, () -> p.createReceipt("S999", TransmissionOutcome.FAILED));
            return p.createReceipt(id, TransmissionOutcome.FAILED);
        }));
        MedicalCentre wrong = new MedicalCentre("MC-LEGACY", "Other centre", DeliveryMode.LEGACY, (p, id) -> false);
        assertThrows(IllegalArgumentException.class, () -> pkg.transmitTo(wrong, "S001"));
        assertTrue(referral.receipts().isEmpty());
        assertEquals(0, calls.get());

        TransmissionReceipt receipt = pkg.transmitTo(centre, "S001");
        referral.recordReceipt(receipt);
        assertEquals(1, receipt.attemptNo());
        assertEquals(1, calls.get());
    }

    @Test
    void oneExpiredDocumentClearsPreparationBeforeFirstValidation() {
        AdvancingClock clock = new AdvancingClock();
        Referral draft = new Referral("R002", patient, practitioner, centre, clock);
        ReferralPackage pkg = new ReferralPackage("PKG002", draft);
        draft.installPackage(pkg);
        draft.changeReason("Synthetic reason");
        pkg.addDocument(new MedicalDocument("D001", "Recent", patient, true, NOW, clock));
        pkg.addDocument(new MedicalDocument("D002", "Boundary", patient, true, NOW.minus(Duration.ofDays(30)), clock));
        assertTrue(pkg.prepare());
        clock.now = NOW.plusNanos(1);
        assertFalse(draft.validate());
        assertEquals(NOW, pkg.preparedAt());
        assertFalse(draft.markValidated());
        assertEquals(ReferralStatus.DRAFT, draft.readiness());
        assertEquals(ReferralStatus.DRAFT, draft.status());
        assertEquals(PackageStatus.DRAFT, pkg.status());
        assertNull(pkg.preparedAt());
        assertTrue(draft.receipts().isEmpty());
        assertTrue(pkg.removeDocument("D002"));
        assertTrue(pkg.prepare());
        assertTrue(draft.markValidated());
    }

    @Test
    void evidenceThatAgesAfterValidationInvalidatesReadinessWithoutDispatching() {
        AdvancingClock clock = new AdvancingClock();
        Referral draft = new Referral("R002", patient, practitioner, centre, clock);
        ReferralPackage pkg = new ReferralPackage("PKG002", draft);
        draft.installPackage(pkg);
        draft.changeReason("Synthetic reason");
        Instant boundary = NOW.minus(Duration.ofDays(30));
        pkg.addDocument(new MedicalDocument("D001", "Synthetic report", patient, true, boundary, clock));
        assertTrue(pkg.prepare());
        assertTrue(draft.markValidated());
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(),
                (p, destination, id) -> fail("Stale evidence must not reach the gateway")));

        clock.now = NOW.plusNanos(1);
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S001"));
        assertTrue(draft.receipts().isEmpty());
        assertEquals(ReferralStatus.DRAFT, draft.readiness());
        assertNull(pkg.preparedAt());
        assertTrue(pkg.removeDocument("D001"));
        pkg.addDocument(new MedicalDocument("D002", "Replacement report", patient, true, clock.instant(), clock));
        assertTrue(pkg.prepare());
        assertTrue(draft.markValidated());
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(),
                (p, destination, id) -> p.createReceipt(id, TransmissionOutcome.FAILED)));
        assertEquals(1, pkg.transmitTo(centre, "S001").attemptNo());
    }

    private static final class AdvancingClock extends Clock {
        private Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private ReferralPackage readyPackage(Referral owner) {
        ReferralPackage pkg = new ReferralPackage("PKG001", owner);
        owner.installPackage(pkg);
        owner.changeReason("Synthetic reason");
        pkg.addDocument(new MedicalDocument("D001", "Synthetic report", patient, true, NOW, CLOCK));
        assertTrue(pkg.prepare());
        assertTrue(owner.markValidated());
        return pkg;
    }

    @Test
    void receiptIdUsesTheExactDispatchedSubmissionKey() {
        ReferralPackage pkg = readyPackage(referral);
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(),
                (p, destination, id) -> p.createReceipt(id, TransmissionOutcome.FAILED)));

        TransmissionReceipt receipt = pkg.transmitTo(centre, "s-A07");
        referral.recordReceipt(receipt);

        assertEquals("s-A07", receipt.submissionId());
        assertEquals("RCPT-s-A07", receipt.receiptId());
        assertSame(receipt, referral.receipts().get(0));
    }

    @Test
    void receiptRequiresPositiveAttemptNumberAndCompleteMetadata() {
        Object owner = new Object();
        TransmissionOutcome outcome = TransmissionOutcome.UNKNOWN;
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new TransmissionReceipt(owner, "S001", 0, NOW, outcome)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new TransmissionReceipt(owner, "S001", -1, NOW, outcome)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new TransmissionReceipt(owner, " ", 1, NOW, outcome)),
                () -> assertThrows(NullPointerException.class,
                        () -> new TransmissionReceipt(null, "S001", 1, NOW, outcome)),
                () -> assertThrows(NullPointerException.class,
                        () -> new TransmissionReceipt(owner, "S001", 1, null, outcome)),
                () -> assertThrows(NullPointerException.class,
                        () -> new TransmissionReceipt(owner, "S001", 1, NOW, null)));
    }
}
