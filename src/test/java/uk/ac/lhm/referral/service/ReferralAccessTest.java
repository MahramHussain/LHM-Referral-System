package uk.ac.lhm.referral.service;

import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.SpecialistReferralPackage;

import static org.junit.jupiter.api.Assertions.*;

class ReferralAccessTest extends WorkflowFixture {
    @Test
    void unknownPractitionerIdIsDeniedWithoutAllocatingAReferral() {
        var service = session(owner);
        String unknownId = "PR999";
        assertNull(data.practitioner(unknownId));

        var denial = assertThrows(ReferralWorkflowException.class,
                () -> service.initiateReferral("P001", unknownId, "MC-WEB"));
        assertEquals("Request unavailable or not authorised.", denial.getMessage());
        assertNull(registry.find("R001"));
        assertThrows(ReferralWorkflowException.class, () -> service.reviewMedicalHistory("P001"));
        assertEquals(0, documentRequests);
        assertTrue(calls.isEmpty());

        Referral draft = service.initiateReferral("P001", "PR001", "MC-WEB");
        assertEquals("R001", draft.referralId());
        assertEquals("PKG001", draft.referralPackage().packageId());
        assertTrue(draft.receipts().isEmpty());
    }

    @Test
    void failedInitiationDoesNotAllocateOrExposeHistory() {
        var service = session(owner);
        assertThrows(ReferralWorkflowException.class, () -> service.initiateReferral("P001", "PR002", "MC-WEB"));
        assertThrows(ReferralWorkflowException.class, () -> service.initiateReferral("missing", "PR001", "MC-WEB"));
        assertThrows(ReferralWorkflowException.class, () -> service.initiateReferral("P001", "PR001", "missing"));
        assertThrows(ReferralWorkflowException.class, () -> session(data.practitioner("PR002"))
                .initiateReferral("P001", "PR002", "MC-WEB"));
        assertThrows(ReferralWorkflowException.class, () -> service.initiateSpecialistReferral("P001", "PR001", "MC-WEB", " "));
        permitted = false;
        assertThrows(ReferralWorkflowException.class, () -> service.initiateReferral("P001", "PR001", "MC-WEB"));
        permitted = true;
        assertThrows(ReferralWorkflowException.class, () -> service.reviewMedicalHistory("P001"));
        assertEquals(0, documentRequests);
        Referral draft = service.initiateReferral("P001", "PR001", "MC-WEB");
        assertEquals("R001", draft.referralId());
        assertEquals("PKG001", draft.referralPackage().packageId());
        assertSame(draft, draft.referralPackage().referral());
        assertEquals(ReferralStatus.DRAFT, draft.status());
        assertTrue(draft.receipts().isEmpty());
        assertThrows(IllegalStateException.class, () -> draft.changeReason("Edit"));
    }

    @Test
    void historyRequiresOwnedWorkflowAndCurrentAccess() {
        var service = session(owner);
        String id = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        var stranger = session(other);
        assertThrows(ReferralWorkflowException.class, () -> stranger.getReferralSnapshot(id));
        assertThrows(ReferralWorkflowException.class, () -> stranger.reviewMedicalHistory("P001"));
        assertThrows(ReferralWorkflowException.class, () -> service.reviewMedicalHistory("P002"));
        permitted = false;
        assertThrows(ReferralWorkflowException.class, () -> service.getReferralSnapshot(id));
        assertThrows(ReferralWorkflowException.class, () -> service.reviewMedicalHistory("P001"));
        assertEquals(0, documentRequests);
        permitted = true;
        var history = service.reviewMedicalHistory("P001");
        assertEquals(6, history.size());
        assertTrue(history.stream().allMatch(d -> d.isSnapshot() && d.belongsTo("P001")));
        assertThrows(UnsupportedOperationException.class, history::clear);
        records = java.util.List.of();
        assertTrue(service.reviewMedicalHistory("P001").isEmpty());
        Referral next = stranger.initiateSpecialistReferral("P002", "PR003", "MC-LEGACY", " Test ");
        assertEquals("R002", next.referralId());
        assertEquals("Test", assertInstanceOf(SpecialistReferralPackage.class, next.referralPackage()).specialty());
        assertEquals("MC-LEGACY", next.centre().centreId());
    }

    @Test
    void specialistDraftViewMatchesNewUnreviewedWorkflow() {
        var service = session(other);
        Referral next = service.initiateSpecialistReferral("P002", "PR003", "MC-LEGACY", " Test ");
        Referral stored = registry.find(next.referralId());
        assertNotSame(stored, next);
        assertEquals(ReferralStatus.DRAFT, stored.status());
        assertNull(stored.reason());
        assertNull(stored.externalCharge());
        assertTrue(stored.receipts().isEmpty());
        assertTrue(stored.resolutions().isEmpty());
        assertSame(data.centre("MC-LEGACY"), stored.centre());
        assertEquals("P002", stored.patient().patientId());
        assertSame(other, stored.practitioner());
        assertEquals(stored.createdAt(), next.createdAt());
        var installed = assertInstanceOf(SpecialistReferralPackage.class, stored.referralPackage());
        assertEquals("Test", installed.specialty());
        assertEquals(installed.specialty(), assertInstanceOf(SpecialistReferralPackage.class,
                next.referralPackage()).specialty());
        assertEquals(installed.packageId(), next.referralPackage().packageId());
        assertSame(stored, installed.referral());
        assertSame(next, next.referralPackage().referral());
        assertTrue(installed.documents().isEmpty());
        assertFalse(registry.historyReviewed(next.referralId()));
        assertTrue(calls.isEmpty());
    }
}
