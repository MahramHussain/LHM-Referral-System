package uk.ac.lhm.referral.integration;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.data.SyntheticData.Reply;
import uk.ac.lhm.referral.domain.IReferralPackageService;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralPackage;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.SpecialistReferralPackage;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;

import static org.junit.jupiter.api.Assertions.*;

class SupportingComponentTest {
    private final SyntheticData data = new SyntheticData();
    private final IClinicalDocumentAccess access = new InMemoryClinicalDocumentAccess(
            data.practitioner("PR001"), data.patient("P001"), data.documents());

    private ReferralPackage installed(SyntheticData fixtures, String centre, boolean specialist) {
        Referral referral = new Referral("R001", fixtures.patient("P001"), fixtures.practitioner("PR001"),
                fixtures.centre(centre), fixtures.clock());
        ReferralPackage pkg = specialist
                ? new SpecialistReferralPackage("PKG", referral, "Synthetic specialty")
                : new ReferralPackage("PKG", referral);
        referral.installPackage(pkg);
        referral.changeReason("Synthetic reason");
        return pkg;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void historyCannotChangeAValidatedPackage(boolean specialist) {
        ReferralPackage pkg = installed(data, "MC-WEB", specialist);
        IReferralPackageService service = pkg;
        MedicalDocument current = access.fetchDocument("D001");
        service.addDocument(current);
        assertTrue(service.prepare());
        assertTrue(pkg.referral().markValidated());
        var preparedAt = pkg.preparedAt();
        MedicalDocument history = access.fetchHistory("P001").stream()
                .filter(doc -> doc.documentId().equals("D008")).findFirst().orElseThrow();
        assertTrue(history.isSnapshot());
        assertTrue(history.isCurrent());
        assertTrue(history.isShareable());

        assertThrows(IllegalArgumentException.class, () -> service.addDocument(history));
        assertEquals(List.of(current), pkg.documents());
        assertEquals(preparedAt, pkg.preparedAt());
        assertEquals(ReferralStatus.VALIDATED, pkg.referral().status());
        assertTrue(pkg.referral().validate());
        assertTrue(pkg.referral().receipts().isEmpty());
    }

    @Test
    void referralSnapshotValidatesButItsDocumentCannotBeReattached() {
        ReferralPackage pkg = installed(data, "MC-WEB", false);
        MedicalDocument current = access.fetchDocument("D001");
        pkg.addDocument(current);
        assertTrue(pkg.prepare());
        assertTrue(pkg.referral().markValidated());
        Referral view = pkg.referral().snapshot();
        MedicalDocument copy = view.referralPackage().documents().get(0);
        assertTrue(copy.isSnapshot());
        assertTrue(pkg.removeDocument(current.documentId()));

        assertTrue(view.referralPackage().isComplete());
        assertTrue(view.validate());
        assertThrows(IllegalArgumentException.class, () -> pkg.addDocument(copy));
        assertTrue(pkg.documents().isEmpty());
        assertNull(pkg.preparedAt());
        assertEquals(ReferralStatus.DRAFT, pkg.referral().status());
        pkg.addDocument(current);
        assertSame(current, pkg.documents().get(0));
        assertTrue(view.validate());
    }

    @ParameterizedTest
    @CsvSource({"MC-WEB,false", "MC-WEB,true", "MC-LEGACY,false", "MC-LEGACY,true"})
    void bothPackageTypesUseTheExistingContract(String centre, boolean specialist) {
        ReferralPackage pkg = installed(data, centre, specialist);
        IReferralPackageService service = pkg;
        assertTrue(access.verifyEligibility("D001", "P001", "PR001"));
        MedicalDocument document = access.fetchDocument("D001");
        service.addDocument(document);
        assertSame(document, pkg.documents().get(0));
        assertTrue(service.prepare());
        assertEquals(data.clock().instant(), pkg.preparedAt());
        Referral referral = pkg.referral();
        assertTrue(referral.markValidated());
        pkg.setGateway(centre.equals("MC-WEB") ? new WebServiceGateway("synthetic-web")
                : new LegacySystemGateway("synthetic-legacy"));
        TransmissionReceipt receipt = service.transmitTo(referral.centre(), "S001");
        assertTrue(receipt.isSuccessful());
        referral.recordReceipt(receipt);

        IPatientNotification notification = new SimulatedPatientNotification(data::patient, List.of(false));
        assertFalse(notification.notifyPatient("P001", "R001"));
        assertFalse(referral.patient().hasReceivedNotification("R001"));
        assertEquals(ReferralStatus.CONFIRMED, referral.status());
        assertEquals(List.of(receipt), referral.receipts());
    }

    @Test
    void rejectedSelectionLeavesPackageEmptyAndUnprepared() {
        ReferralPackage pkg = installed(data, "MC-WEB", false);
        IReferralPackageService service = pkg;
        for (String id : List.of("D002", "D003", "D004", "D005", "D006", "D007")) {
            if (access.verifyEligibility(id, "P001", "PR001")) {
                service.addDocument(access.fetchDocument(id));
            }
        }
        assertTrue(pkg.documents().isEmpty());
        assertFalse(service.prepare());
        assertNull(pkg.preparedAt());
        assertTrue(pkg.referral().receipts().isEmpty());
    }

    @Test
    void scriptedRoutesHaveIndependentReplies() {
        SyntheticData fixtures = new SyntheticData(data.clock(), List.of(Reply.REJECT), List.of(Reply.TIMEOUT));
        ReferralPackage web = installed(fixtures, "MC-WEB", false);
        ReferralPackage legacy = installed(fixtures, "MC-LEGACY", true);
        for (ReferralPackage pkg : List.of(web, legacy)) {
            pkg.addDocument(fixtures.documents().get(0));
            assertTrue(pkg.prepare());
            assertTrue(pkg.referral().markValidated());
        }
        web.setGateway(new WebServiceGateway("synthetic-web"));
        legacy.setGateway(new LegacySystemGateway("synthetic-legacy"));
        assertEquals(TransmissionOutcome.UNKNOWN, legacy.transmitTo(legacy.referral().centre(), "S001").outcome());
        assertEquals(TransmissionOutcome.FAILED, web.transmitTo(web.referral().centre(), "S002").outcome());
    }
}
