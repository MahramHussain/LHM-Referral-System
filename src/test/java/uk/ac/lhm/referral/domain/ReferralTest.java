package uk.ac.lhm.referral.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReferralTest {
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final Patient patient = new Patient("P001", "Synthetic patient", true);
    private final Practitioner practitioner = new Practitioner("PR001", "Synthetic practitioner", true);
    private final MedicalCentre centre = new MedicalCentre("MC-WEB", "Synthetic centre", DeliveryMode.WEB_SERVICE,
            (pkg, id) -> false);
    private final Referral referral = new Referral("R001", patient, practitioner, centre, CLOCK);

    @Test
    void requiresPartiesAndAllowsDraftWithoutPackageOrReceipt() {
        assertSame(patient, referral.patient());
        assertSame(practitioner, referral.practitioner());
        assertSame(centre, referral.centre());
        assertEquals(NOW, referral.createdAt());
        assertEquals(ReferralStatus.DRAFT, referral.status());
        assertNull(referral.referralPackage());
        assertTrue(referral.receipts().isEmpty());
        assertFalse(referral.validate());

        assertThrows(IllegalArgumentException.class, () -> new Referral(" ", patient, practitioner, centre, CLOCK));
        assertThrows(NullPointerException.class, () -> new Referral("R002", null, practitioner, centre, CLOCK));
        assertThrows(NullPointerException.class, () -> new Referral("R002", patient, null, centre, CLOCK));
        assertThrows(NullPointerException.class, () -> new Referral("R002", patient, practitioner, null, CLOCK));
        assertThrows(NullPointerException.class, () -> new Referral("R002", patient, practitioner, centre, null));
        assertThrows(IllegalArgumentException.class,
                () -> new MedicalCentre(" ", "Synthetic centre", DeliveryMode.LEGACY, (pkg, id) -> false));
        assertThrows(NullPointerException.class,
                () -> new MedicalCentre("MC-L", "Synthetic centre", null, (pkg, id) -> false));
    }

    @Test
    void anOwnedPackageCannotBeSharedOrReplaced() {
        ReferralPackage pkg = installPackage();
        Referral other = new Referral("R001", patient, practitioner, centre, CLOCK);

        assertSame(referral, pkg.referral());
        assertSame(pkg, referral.referralPackage());
        assertThrows(IllegalArgumentException.class, () -> other.installPackage(pkg));
        assertThrows(IllegalStateException.class,
                () -> referral.installPackage(new ReferralPackage("PKG002", referral)));
        assertNull(other.referralPackage());
        assertSame(pkg, referral.referralPackage());
    }

    @Test
    void packageChecksAllEligibilityPredicatesAndKeepsCollectionsReadOnly() {
        ReferralPackage pkg = installPackage();
        MedicalDocument current = document(patient, true, NOW);
        Patient otherPatient = new Patient("P002", "Other patient", false);

        assertFalse(pkg.isComplete());
        assertFalse(pkg.prepare());
        assertNull(pkg.preparedAt());
        assertThrows(IllegalArgumentException.class, () -> pkg.addDocument(document(otherPatient, true, NOW)));
        assertThrows(IllegalArgumentException.class, () -> pkg.addDocument(document(patient, false, NOW)));
        assertThrows(IllegalArgumentException.class, () -> pkg.addDocument(document(patient, true, null)));
        assertTrue(pkg.documents().isEmpty());

        pkg.addDocument(current);
        assertTrue(pkg.isComplete());
        assertTrue(pkg.prepare());
        assertEquals(NOW, pkg.preparedAt());
        assertThrows(IllegalArgumentException.class, () -> pkg.addDocument(document(patient, true, NOW)));
        assertThrows(UnsupportedOperationException.class, () -> pkg.documents().clear());
        assertEquals(List.of(current), pkg.documents());
        assertEquals(ReferralStatus.PREPARED, referral.readiness());

        assertFalse(pkg.removeDocument("D999"));
        assertEquals(NOW, pkg.preparedAt());
        assertTrue(pkg.removeDocument("D001"));
        assertFalse(pkg.isComplete());
        assertNull(pkg.preparedAt());
        assertEquals(PackageStatus.DRAFT, pkg.status());
        assertEquals(ReferralStatus.DRAFT, referral.readiness());
    }

    @Test
    void validatesWithoutAdvancingStateAndRequiresPreparationAfterEdits() {
        ReferralPackage pkg = installPackage();
        pkg.addDocument(document(patient, true, NOW));
        assertTrue(pkg.prepare());
        assertFalse(referral.validate());
        assertFalse(referral.markValidated());
        assertEquals(NOW, pkg.preparedAt());
        assertEquals(PackageStatus.PREPARED, pkg.status());
        assertNull(referral.externalCharge());
        assertThrows(IllegalArgumentException.class, () -> referral.changeReason(" "));
        assertThrows(IllegalArgumentException.class, () -> referral.changeExternalCharge(BigDecimal.valueOf(-1)));
        assertEquals(ReferralStatus.PREPARED, referral.status());

        referral.changeReason("  Synthetic reason  ");
        referral.changeExternalCharge(BigDecimal.ZERO);
        assertEquals("Synthetic reason", referral.reason());
        assertEquals(BigDecimal.ZERO, referral.externalCharge());
        assertFalse(referral.validate());
        assertTrue(pkg.prepare());
        assertTrue(referral.validate());
        assertTrue(referral.receipts().isEmpty());
        assertEquals(ReferralStatus.PREPARED, referral.status());
        assertTrue(referral.markValidated());
        assertEquals(ReferralStatus.VALIDATED, referral.readiness());
        referral.changeExternalCharge(new BigDecimal("40.50"));
        assertEquals(new BigDecimal("40.50"), referral.externalCharge());
        assertEquals(ReferralStatus.DRAFT, referral.readiness());
        referral.changeExternalCharge(null);
        assertNull(referral.externalCharge());
    }

    @Test
    void rejectsDomainValidationForAnUnauthorisedPractitioner() {
        Practitioner unauthorised = new Practitioner("PR002", "Other practitioner", false);
        Referral other = new Referral("R002", patient, unauthorised, centre, CLOCK);
        ReferralPackage pkg = new ReferralPackage("PKG002", other);
        other.installPackage(pkg);
        other.changeReason("Synthetic reason");
        pkg.addDocument(document(patient, true, NOW));
        assertTrue(pkg.prepare());

        assertFalse(other.validate());
        assertFalse(other.markValidated());
    }

    @Test
    void sharesTheSameDocumentAcrossPackagesForTheSamePatient() {
        MedicalDocument current = document(patient, true, NOW);
        ReferralPackage first = installPackage();
        Referral other = new Referral("R002", patient, practitioner, centre, CLOCK);
        ReferralPackage second = new ReferralPackage("PKG002", other);
        other.installPackage(second);
        first.addDocument(current);
        second.addDocument(current);

        assertTrue(first.removeDocument(current.documentId()));
        assertTrue(first.documents().isEmpty());
        assertSame(current, second.documents().get(0));
    }

    @Test
    void patientIdMatchesAcrossRecordsWithoutRewritingDocumentOwnerInSnapshot() {
        ReferralPackage pkg = installPackage();
        Patient recordOwner = new Patient(patient.patientId(), "Synthetic record name", false);
        MedicalDocument record = document(recordOwner, true, NOW);
        pkg.addDocument(record);
        assertTrue(pkg.prepare());
        assertSame(recordOwner, pkg.documents().get(0).patient());

        Referral view = referral.snapshot();
        MedicalDocument copy = view.referralPackage().documents().get(0);
        assertTrue(copy.belongsTo(view.patient().patientId()));
        assertNotSame(recordOwner, copy.patient());
        assertEquals(recordOwner.name(), copy.patient().name());
        assertFalse(copy.patient().notificationEnabled());
        assertEquals(patient.name(), view.patient().name());
        assertTrue(view.patient().notificationEnabled());
        assertTrue(view.referralPackage().isComplete());
    }

    @Test
    void snapshotPreservesNavigationWithoutSharingManagedCapabilities() {
        ReferralPackage pkg = installPackage();
        pkg.addDocument(document(patient, true, NOW));
        pkg.prepare();
        IReferralExchange exchange = new ScriptedExchange(centre.deliveryMode(),
                (p, c, id) -> fail("Snapshot must never invoke the live exchange"));
        pkg.setGateway(exchange);
        Referral snapshot = referral.snapshot();
        ReferralPackage packageView = snapshot.referralPackage();

        assertThrows(IllegalArgumentException.class, () -> pkg.snapshotFor(referral));
        assertNotSame(referral, snapshot);
        assertNotSame(pkg, packageView);
        assertSame(snapshot, packageView.referral());
        assertEquals(pkg.packageId(), packageView.packageId());
        assertEquals(NOW, packageView.preparedAt());
        assertSame(snapshot.patient(), packageView.documents().get(0).patient());
        assertNotSame(patient, snapshot.patient());
        assertNotSame(centre, snapshot.centre());

        assertThrows(IllegalStateException.class, () -> snapshot.changeReason("Unexpected edit"));
        assertThrows(IllegalStateException.class, () -> packageView.removeDocument("D001"));
        assertThrows(IllegalStateException.class, () -> packageView.setGateway(exchange));
        assertThrows(IllegalStateException.class, () -> packageView.transmitTo(snapshot.centre(), "S001"));
        assertThrows(IllegalStateException.class, () -> snapshot.centre().receivePackage(pkg, "S001"));
        assertThrows(IllegalStateException.class, () -> snapshot.patient().receiveNotification("R001"));
        assertThrows(IllegalStateException.class,
                () -> packageView.documents().get(0).patient().receiveNotification("R001"));
        assertFalse(patient.hasReceivedNotification("R001"));
        assertTrue(referral.receipts().isEmpty());

        assertTrue(pkg.removeDocument("D001"));
        assertEquals(1, packageView.documents().size());
        assertEquals(PackageStatus.PREPARED, packageView.status());
    }

    private ReferralPackage installPackage() {
        ReferralPackage pkg = new ReferralPackage("PKG001", referral);
        referral.installPackage(pkg);
        return pkg;
    }

    private MedicalDocument document(Patient owner, boolean sharing, Instant checked) {
        return new MedicalDocument("D001", "Synthetic report", owner, sharing, checked, CLOCK);
    }
}
