package uk.ac.lhm.referral.integration;

import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.IReferralExchange;
import uk.ac.lhm.referral.domain.MedicalCentre;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.ModeSpecificExchange;
import uk.ac.lhm.referral.domain.Patient;
import uk.ac.lhm.referral.domain.Practitioner;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralPackage;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.ScriptedExchange;
import uk.ac.lhm.referral.domain.SpecialistReferralPackage;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;

import static org.junit.jupiter.api.Assertions.*;

class BridgeTest {
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final WebServiceGateway web = new WebServiceGateway("  https://centre.invalid/referrals  ");
    private final LegacySystemGateway legacy = new LegacySystemGateway("  TEST-LINK  ");
    private final List<String> received = new ArrayList<>();

    private ReferralPackage prepared(DeliveryMode mode, boolean specialist, String... replies) {
        Iterator<String> script = List.of(replies).iterator();
        MedicalCentre centre = new MedicalCentre("MC-" + mode, "Synthetic centre", mode, (pkg, id) -> {
            assertSame(pkg, pkg.referral().referralPackage());
            assertEquals(ReferralStatus.VALIDATED, pkg.referral().status());
            received.add(id);
            assertTrue(script.hasNext(), "Unexpected centre call");
            return switch (script.next()) {
                case "ACK" -> true;
                case "REJECT" -> false;
                case "TIMEOUT" -> throw new UncheckedIOException(new SocketTimeoutException("Simulated timeout"));
                default -> fail("Unknown test reply");
            };
        });
        Patient patient = new Patient("P001", "Synthetic patient", true);
        Referral referral = new Referral(specialist ? "R002" : "R001", patient,
                new Practitioner("PR001", "Test", true), centre, CLOCK);
        ReferralPackage pkg = specialist
                ? new SpecialistReferralPackage("PKG", referral, "Synthetic specialty")
                : new ReferralPackage("PKG", referral);
        referral.installPackage(pkg);
        referral.changeReason("Synthetic reason");
        pkg.addDocument(new MedicalDocument("D001", "Report", patient, true, NOW, CLOCK));
        assertTrue(pkg.prepare());
        assertTrue(referral.markValidated());
        return pkg;
    }

    private ModeSpecificExchange gateway(DeliveryMode mode) {
        return switch (mode) {
            case WEB_SERVICE -> web;
            case LEGACY -> legacy;
        };
    }

    @Test
    void providersRequireDistinctNonblankConfiguration() {
        assertEquals("https://centre.invalid/referrals", web.endpoint());
        assertEquals("TEST-LINK", legacy.connectionId());
        assertThrows(IllegalArgumentException.class, () -> new WebServiceGateway(" "));
        assertThrows(IllegalArgumentException.class, () -> new LegacySystemGateway("\t"));
        assertThrows(IllegalArgumentException.class, () -> new WebServiceGateway(null));
        assertThrows(IllegalArgumentException.class, () -> new LegacySystemGateway(null));
    }

    @ParameterizedTest
    @CsvSource({"WEB_SERVICE,false", "LEGACY,false", "WEB_SERVICE,true", "LEGACY,true"})
    void sendsOnceThroughSelectedProvider(DeliveryMode mode, boolean specialist) {
        ReferralPackage pkg = prepared(mode, specialist, "ACK");
        Referral referral = pkg.referral();
        assertEquals(specialist, pkg instanceof SpecialistReferralPackage);
        ModeSpecificExchange selected = gateway(mode);
        List<TransmissionReceipt> returned = new ArrayList<>();
        pkg.setGateway(new ScriptedExchange(selected.deliveryMode(), (actual, centre, id) -> {
            assertSame(pkg, actual);
            assertSame(referral.centre(), centre);
            assertEquals("S001", id);
            assertTrue(returned.isEmpty());
            TransmissionReceipt result = selected.transmit(actual, centre, id);
            returned.add(result);
            return result;
        }));

        TransmissionReceipt receipt = pkg.transmitTo(referral.centre(), "S001");
        assertEquals(List.of("S001"), received);
        assertEquals(List.of(receipt), returned);
        assertEquals(1, receipt.attemptNo());
        assertEquals("S001", receipt.submissionId());
        assertEquals(NOW, receipt.sentAt());
        assertEquals(TransmissionOutcome.CONFIRMED, receipt.outcome());
        assertTrue(receipt.isSuccessful());
        assertTrue(referral.receipts().isEmpty());
        referral.recordReceipt(receipt);
        assertEquals(List.of(receipt), referral.receipts());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(referral.centre(), "S002"));
        assertEquals(List.of("S001"), received);
    }

    @ParameterizedTest
    @EnumSource(DeliveryMode.class)
    void oneProviderCanServeBothPackageTypesWithSeparateHistories(DeliveryMode mode) {
        ReferralPackage standard = prepared(mode, false, "ACK");
        ReferralPackage specialist = prepared(mode, true, "REJECT");
        IReferralExchange shared = gateway(mode);
        standard.setGateway(shared);
        specialist.setGateway(shared);

        TransmissionReceipt first = standard.transmitTo(standard.referral().centre(), "S001");
        standard.referral().recordReceipt(first);
        TransmissionReceipt second = specialist.transmitTo(specialist.referral().centre(), "S002");
        specialist.referral().recordReceipt(second);
        assertEquals(List.of("S001", "S002"), received);
        assertTrue(first.isSuccessful());
        assertEquals(TransmissionOutcome.FAILED, second.outcome());
        assertEquals(1, second.attemptNo());
        assertEquals(List.of(first), standard.referral().receipts());
        assertEquals(List.of(second), specialist.referral().receipts());
    }

    @ParameterizedTest
    @EnumSource(DeliveryMode.class)
    void rejectsMissingAndMismatchedProvidersBeforeReservingAnAttempt(DeliveryMode mode) {
        ReferralPackage pkg = prepared(mode, false, "ACK");
        Referral referral = pkg.referral();
        MedicalCentre centre = referral.centre();
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S001"));
        IReferralExchange wrong = mode == DeliveryMode.LEGACY ? web : legacy;
        pkg.setGateway(wrong);
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S001"));
        assertThrows(IllegalArgumentException.class, () -> wrong.transmit(pkg, centre, "S001"));
        assertThrows(IllegalStateException.class, () -> gateway(mode).transmit(pkg, centre, "S001"));
        assertTrue(referral.receipts().isEmpty());
        assertTrue(received.isEmpty());
        assertEquals(ReferralStatus.VALIDATED, referral.status());

        pkg.setGateway(gateway(mode));
        TransmissionReceipt receipt = pkg.transmitTo(centre, "S001");
        referral.recordReceipt(receipt);
        assertEquals(1, receipt.attemptNo());
        assertTrue(receipt.isSuccessful());
        assertEquals(List.of("S001"), received);
    }

    @ParameterizedTest
    @EnumSource(DeliveryMode.class)
    void rejectionAllowsExplicitRevalidatedRetryWithNewId(DeliveryMode mode) {
        ReferralPackage pkg = prepared(mode, true, "REJECT", "ACK");
        Referral referral = pkg.referral();
        pkg.setGateway(gateway(mode));
        TransmissionReceipt first = pkg.transmitTo(referral.centre(), "S001");
        referral.recordReceipt(first);
        assertEquals(TransmissionOutcome.FAILED, first.outcome());
        assertEquals(1, first.attemptNo());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(referral.centre(), "S002"));
        assertTrue(referral.markValidated());
        assertThrows(IllegalArgumentException.class, () -> pkg.transmitTo(referral.centre(), "S001"));
        assertEquals(List.of("S001"), received);

        TransmissionReceipt second = pkg.transmitTo(referral.centre(), "S002");
        referral.recordReceipt(second);
        assertEquals(List.of("S001", "S002"), received);
        assertEquals(List.of(first, second), referral.receipts());
        assertEquals("S001", first.submissionId());
        assertEquals("S002", second.submissionId());
        assertEquals(2, second.attemptNo());
        assertEquals(TransmissionOutcome.FAILED, first.outcome());
        assertTrue(second.isSuccessful());
    }

    @ParameterizedTest
    @EnumSource(DeliveryMode.class)
    void timeoutReturnsUnknownFromProviderAndBlocksResend(DeliveryMode mode) {
        ReferralPackage pkg = prepared(mode, true, "TIMEOUT");
        Referral referral = pkg.referral();
        List<TransmissionReceipt> returned = new ArrayList<>();
        ModeSpecificExchange selected = gateway(mode);
        pkg.setGateway(new ScriptedExchange(selected.deliveryMode(), (p, c, id) -> {
            TransmissionReceipt reply = selected.transmit(p, c, id);
            returned.add(reply);
            return reply;
        }));
        TransmissionReceipt receipt = pkg.transmitTo(referral.centre(), "S001");
        assertEquals(List.of(receipt), returned);
        assertEquals("S001", receipt.submissionId());
        assertEquals(TransmissionOutcome.UNKNOWN, receipt.outcome());
        referral.recordReceipt(receipt);
        assertEquals(ReferralStatus.UNKNOWN, referral.status());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(referral.centre(), "S002"));
        assertThrows(IllegalStateException.class, () -> pkg.removeDocument("D001"));
        assertEquals(List.of(receipt), referral.receipts());
        assertEquals(List.of("S001"), received);
    }

    @ParameterizedTest
    @EnumSource(DeliveryMode.class)
    void rejectsUndeclaredModeBeforeDispatch(DeliveryMode mode) {
        ReferralPackage pkg = prepared(mode, false, "ACK");
        Referral referral = pkg.referral();
        ModeSpecificExchange wrong = mode == DeliveryMode.LEGACY ? web : legacy;
        List<String> calls = new ArrayList<>();
        // This wrapper hides the underlying provider's incompatible mode.
        pkg.setGateway((p, centre, id) -> {
            calls.add(id);
            return wrong.transmit(p, centre, id);
        });
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(referral.centre(), "S001"));
        assertTrue(calls.isEmpty());
        assertTrue(received.isEmpty());
        assertTrue(referral.receipts().isEmpty());
        assertEquals(ReferralStatus.VALIDATED, referral.status());

        pkg.setGateway(gateway(mode));
        TransmissionReceipt receipt = pkg.transmitTo(referral.centre(), "S001");
        referral.recordReceipt(receipt);
        assertEquals(1, receipt.attemptNo());
        assertTrue(receipt.isSuccessful());
        assertEquals(List.of("S001"), received);
    }

    @Test
    void rejectsNullModeBeforeDispatch() {
        ReferralPackage pkg = prepared(DeliveryMode.WEB_SERVICE, false, "ACK");
        Referral referral = pkg.referral();
        pkg.setGateway(new ScriptedExchange(null, (p, centre, id) ->
                fail("A provider reporting a null mode must never transmit")));

        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(referral.centre(), "S001"));
        assertTrue(received.isEmpty());
        assertTrue(referral.receipts().isEmpty());
        assertEquals(ReferralStatus.VALIDATED, referral.status());

        pkg.setGateway(web);
        TransmissionReceipt receipt = pkg.transmitTo(referral.centre(), "S001");
        referral.recordReceipt(receipt);
        assertEquals(1, receipt.attemptNo());
        assertTrue(receipt.isSuccessful());
        assertEquals(List.of("S001"), received);
    }

    @Test
    void incompatibleProviderNeverEntersTransmit() {
        ReferralPackage pkg = prepared(DeliveryMode.LEGACY, false);
        pkg.setGateway(new ModeSpecificExchange() {
            @Override
            public DeliveryMode deliveryMode() {
                return DeliveryMode.WEB_SERVICE;
            }

            @Override
            public TransmissionReceipt transmit(ReferralPackage p, MedicalCentre centre, String id) {
                return fail("Mode check must run before gateway invocation");
            }
        });
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(pkg.referral().centre(), "S001"));
        assertTrue(received.isEmpty());
        assertTrue(pkg.referral().receipts().isEmpty());
    }
}
