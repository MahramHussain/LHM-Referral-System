package uk.ac.lhm.referral.integration;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.domain.MedicalDocument;

import static org.junit.jupiter.api.Assertions.*;

class ClinicalDocumentAccessTest {
    private final SyntheticData data = new SyntheticData();
    private final IClinicalDocumentAccess access = new InMemoryClinicalDocumentAccess(
            data.practitioner("PR001"), data.patient("P001"), data.documents());

    @Test
    void historySeparatesPermissionToViewFromEligibilityToShare() {
        List<MedicalDocument> history = access.fetchHistory("P001");
        assertEquals(List.of("D001", "D003", "D004", "D006", "D007", "D008"),
                history.stream().map(MedicalDocument::documentId).toList());
        assertTrue(history.stream().allMatch(doc -> doc.belongsTo("P001")));
        assertFalse(history.get(2).isShareable());
        assertThrows(UnsupportedOperationException.class, history::clear);
        assertNotSame(data.patient("P001"), history.get(0).patient());
        assertThrows(IllegalStateException.class, () -> history.get(0).patient().receiveNotification("R001"));
        assertFalse(data.patient("P001").hasReceivedNotification("R001"));
    }

    @Test
    void deniedHistoryIsDistinctFromPermittedEmptyHistory() {
        IClinicalDocumentAccess empty = new InMemoryClinicalDocumentAccess(
                data.practitioner("PR001"), data.patient("P001"), List.of());
        assertEquals(List.of(), empty.fetchHistory("P001"));
        assertThrows(SecurityException.class, () -> access.fetchHistory("P002"));
        assertThrows(SecurityException.class, () -> access.fetchHistory(null));
        assertNull(access.fetchDocument("D002"));
        assertNull(access.fetchDocument("D005"));
        assertNull(access.fetchDocument(null));
        assertFalse(access.verifyEligibility("D002", "P002", "PR001"));
        assertFalse(access.verifyEligibility("D001", "P002", "PR001"));
        assertFalse(access.verifyEligibility("D001", "P001", "PR002"));
        assertFalse(access.verifyEligibility("D001", "P001", "missing"));
    }

    @Test
    void unauthorisedIdentityCannotBorrowAnAuthorisedId() {
        IClinicalDocumentAccess denied = new InMemoryClinicalDocumentAccess(
                data.practitioner("PR002"), data.patient("P001"), data.documents());
        assertThrows(SecurityException.class, () -> denied.fetchHistory("P001"));
        assertNull(denied.fetchDocument("D001"));
        assertFalse(denied.verifyEligibility("D001", "P001", "PR001"));
        assertFalse(denied.verifyEligibility("D001", "P001", "PR002"));
    }

    @Test
    void secondPatientHasIndependentAccessById() {
        IClinicalDocumentAccess other = new InMemoryClinicalDocumentAccess(
                data.practitioner("PR001"), new SyntheticData().patient("P002"), data.documents());
        assertEquals("D002", other.fetchDocument("D002").documentId());
        assertTrue(other.verifyEligibility("D002", "P002", "PR001"));
        assertNull(other.fetchDocument("D001"));
        assertEquals(1, other.fetchHistory("P002").size());
    }

    @ParameterizedTest
    @CsvSource({"D001,true", "D002,false", "D003,false", "D004,false",
            "D005,false", "D006,false", "D007,false", "D008,true"})
    void checksOwnershipSharingAndFreshness(String id, boolean eligible) {
        assertEquals(eligible, access.verifyEligibility(id, "P001", "PR001"));
    }

    @Test
    void rejectsHistoryAsAuthoritativeEvidenceEvenWhileFresh() {
        MedicalDocument view = access.fetchHistory("P001").get(0);
        assertTrue(view.isCurrent());
        assertTrue(view.isShareable());
        assertThrows(IllegalArgumentException.class, () -> new InMemoryClinicalDocumentAccess(
                data.practitioner("PR001"), data.patient("P001"), List.of(view)));
        assertThrows(IllegalArgumentException.class, () -> new InMemoryClinicalDocumentAccess(
                data.practitioner("PR001"), data.patient("P001"), List.of(view.snapshot())));
        assertTrue(access.verifyEligibility(view.documentId(), "P001", "PR001"));
    }

    @Test
    void historyFreezesObservationButAttachmentStillExpires() {
        class TestClock extends Clock {
            Instant now = data.clock().instant();
            public Instant instant() { return now; }
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        }
        TestClock clock = new TestClock();
        SyntheticData timed = new SyntheticData(clock, List.of(), List.of());
        IClinicalDocumentAccess records = new InMemoryClinicalDocumentAccess(
                timed.practitioner("PR001"), timed.patient("P001"), timed.documents());
        MedicalDocument history = records.fetchHistory("P001").stream()
                .filter(doc -> doc.documentId().equals("D008")).findFirst().orElseThrow();
        MedicalDocument current = records.fetchDocument("D008");
        assertTrue(current.isCurrent());
        clock.now = clock.now.plusNanos(1);
        assertTrue(history.isCurrent());
        assertFalse(current.isCurrent());
        assertFalse(records.verifyEligibility("D008", "P001", "PR001"));
    }

    @Test
    void rejectsAmbiguousIdsAndDefensivelyCopiesInput() {
        MedicalDocument doc = data.documents().get(0);
        assertThrows(IllegalArgumentException.class, () -> new InMemoryClinicalDocumentAccess(
                data.practitioner("PR001"), data.patient("P001"), List.of(doc, doc)));
        List<MedicalDocument> source = new ArrayList<>(List.of(doc));
        IClinicalDocumentAccess records = new InMemoryClinicalDocumentAccess(
                data.practitioner("PR001"), data.patient("P001"), source);
        source.clear();
        assertEquals("D001", records.fetchDocument("D001").documentId());
    }
}
