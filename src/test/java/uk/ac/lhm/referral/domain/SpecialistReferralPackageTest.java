package uk.ac.lhm.referral.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpecialistReferralPackageTest {
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final Patient patient = new Patient("P001", "Synthetic patient", true);
    private final MedicalCentre centre = new MedicalCentre("MC", "Test centre", DeliveryMode.WEB_SERVICE,
            (pkg, id) -> fail("Preparation must not dispatch"));
    private final Referral referral = new Referral("R001", patient,
            new Practitioner("PR001", "Synthetic practitioner", true), centre, CLOCK);
    private final MedicalDocument document = new MedicalDocument("D001", "Report", patient, true, NOW, CLOCK);

    @Test
    void blankSpecialtyRejectsPreparationEvenWithEligibleEvidence() {
        ReferralPackage pkg = new SpecialistReferralPackage("PKG", referral, "  \t ");
        referral.installPackage(pkg);
        referral.changeReason("Synthetic reason");
        pkg.addDocument(document);
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(),
                (p, c, id) -> fail("An incomplete referral must not reach the gateway")));

        assertFalse(pkg.prepare());
        assertEquals(PackageStatus.DRAFT, pkg.status());
        assertNull(pkg.preparedAt());
        assertFalse(referral.markValidated());
        assertThrows(IllegalStateException.class, () -> pkg.transmitTo(centre, "S001"));
        assertTrue(referral.receipts().isEmpty());
    }

    @Test
    void requiresAnInstalledPackageAndPreservesStandardPreparationRules() {
        SpecialistReferralPackage pkg = new SpecialistReferralPackage("PKG", referral, "  Synthetic specialty  ");
        assertThrows(IllegalStateException.class, pkg::prepare);
        referral.installPackage(pkg);
        assertEquals("Synthetic specialty", pkg.specialty());
        assertFalse(pkg.prepare());
        assertNull(pkg.preparedAt());

        IReferralPackageService service = pkg;
        service.addDocument(document);
        assertTrue(service.prepare());
        assertEquals(NOW, pkg.preparedAt());
        assertEquals(ReferralStatus.PREPARED, referral.readiness());
        assertTrue(pkg.removeDocument("D001"));
        assertFalse(service.prepare());
        assertNull(pkg.preparedAt());
    }

    @Test
    void copyingASpecialistPackageCannotTransferPreparedEvidenceToALiveReferral() {
        SpecialistReferralPackage pkg = new SpecialistReferralPackage("PKG", referral, "Synthetic specialty");
        referral.installPackage(pkg);
        pkg.addDocument(document);
        assertTrue(pkg.prepare());
        Referral other = new Referral("R002", new Patient("P002", "Other patient", false),
                referral.practitioner(), centre, CLOCK);
        Referral otherOwner = new Referral("R001", other.patient(), referral.practitioner(), centre, CLOCK);

        assertThrows(IllegalArgumentException.class, () -> pkg.snapshotFor(other));
        assertThrows(IllegalArgumentException.class, () -> pkg.snapshotFor(other.snapshot()));
        assertThrows(IllegalArgumentException.class, () -> pkg.snapshotFor(otherOwner.snapshot()));
        assertThrows(IllegalArgumentException.class, () -> pkg.snapshotFor(referral));
        assertNull(other.referralPackage());
        assertSame(patient, pkg.documents().get(0).patient());
    }

    @Test
    void specialistSnapshotRetainsItsSubtypeAndCannotReachManagedState() {
        SpecialistReferralPackage pkg = new SpecialistReferralPackage("PKG", referral, "Synthetic specialty");
        referral.installPackage(pkg);
        referral.changeReason("Synthetic reason");
        pkg.addDocument(document);
        assertTrue(pkg.prepare());
        assertTrue(referral.markValidated());
        pkg.setGateway(new ScriptedExchange(centre.deliveryMode(),
                (p, c, id) -> fail("Snapshot reached the exchange")));

        Referral snapshot = referral.snapshot();
        SpecialistReferralPackage view = assertInstanceOf(SpecialistReferralPackage.class, snapshot.referralPackage());
        assertNotSame(pkg, view);
        assertSame(snapshot, view.referral());
        assertEquals(pkg.specialty(), view.specialty());
        assertEquals(NOW, view.preparedAt());
        assertTrue(snapshot.validate());
        assertSame(snapshot.patient(), view.documents().get(0).patient());
        assertThrows(IllegalStateException.class, view::prepare);
        assertThrows(IllegalStateException.class, () -> view.removeDocument("D001"));
        assertThrows(IllegalStateException.class, () -> view.transmitTo(snapshot.centre(), "S001"));
        assertThrows(IllegalStateException.class, () -> view.documents().get(0).patient().receiveNotification("R001"));
        assertTrue(pkg.removeDocument("D001"));
        assertEquals(1, view.documents().size());
        assertEquals(PackageStatus.PREPARED, view.status());
    }
}
