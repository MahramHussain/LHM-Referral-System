package uk.ac.lhm.referral.service;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralStatus;

import static org.junit.jupiter.api.Assertions.*;

class ReferralPreparationTest extends WorkflowFixture {
    private final ReferralManagementSystem service = session(owner);
    private final Referral original = service.initiateReferral("P001", "PR001", "MC-WEB");
    private final String id = original.referralId();

    @Test
    void reasonBlankAfterTrimmingCannotEnableValidation() {
        service.reviewMedicalHistory("P001");
        assertTrue(service.attachDocument(id, "D001"));
        assertTrue(service.preparePackage(id));
        boolean accepted = service.setReferralReason(id, "\0");
        Referral after = service.getReferralSnapshot(id);
        assertTrue(service.preparePackage(id));
        boolean validated = service.validateReferral(id);
        assertAll(
                () -> assertFalse(accepted),
                () -> assertNull(after.reason()),
                () -> assertEquals(ReferralStatus.PREPARED, after.status()),
                () -> assertFalse(validated),
                () -> assertTrue(calls.isEmpty()));
    }

    @Test
    void reasonBlankAfterTrimmingPreservesValidatedReferral() {
        String readyId = ready(service, "MC-WEB", false);
        assertFalse(service.setReferralReason(readyId, "\0\u2003\0"));
        Referral after = service.getReferralSnapshot(readyId);
        assertEquals("Synthetic reason", after.reason());
        assertEquals(ReferralStatus.VALIDATED, after.status());
        assertEquals(data.clock().instant(), after.referralPackage().preparedAt());
        assertEquals(List.of("Enter a nonblank referral reason."), messages);
        assertTrue(after.receipts().isEmpty());
        assertTrue(calls.isEmpty());
    }

    @Test
    void ineligibleSelectionsAndIncompletePreparationAreRecoverable() {
        service.reviewMedicalHistory("P001");
        for (String doc : List.of("D002", "D003", "D004", "D005", "D006", "D007", " ")) {
            assertFalse(service.attachDocument(id, doc));
        }
        assertFalse(service.attachDocument(id, null));
        assertFalse(service.preparePackage(id));
        assertFalse(service.validateReferral(id));
        assertTrue(service.getReferralSnapshot(id).referralPackage().documents().isEmpty());
        assertEquals(10, messages.size());
        assertTrue(messages.stream().noneMatch(m -> m.contains("P002") || m.contains("D002")));
        assertTrue(service.attachDocument(id, "D001"));
        assertFalse(service.validateReferral(id));
        assertTrue(service.preparePackage(id));
        assertFalse(service.validateReferral(id));
        assertEquals(ReferralStatus.PREPARED, service.getReferralSnapshot(id).status());
        assertTrue(service.setReferralReason(id, " Synthetic reason "));
        assertEquals(ReferralStatus.DRAFT, service.getReferralSnapshot(id).status());
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        assertTrue(original.referralPackage().documents().isEmpty());
        assertNull(original.reason());
    }

    @Test
    void rejectedEditsPreserveReadinessAndAcceptedEditsClearIt() {
        service.reviewMedicalHistory("P001");
        assertTrue(service.setReferralReason(id, "Synthetic"));
        assertTrue(service.setExternalCharge(id, BigDecimal.TEN));
        assertTrue(service.attachDocument(id, "D008"));
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        assertFalse(service.attachDocument(id, "D008"));
        assertFalse(service.removeDocument(id, "absent"));
        assertFalse(service.setExternalCharge(id, BigDecimal.ONE.negate()));
        assertFalse(service.setReferralReason(id, " "));
        Referral snapshot = service.getReferralSnapshot(id);
        assertEquals(ReferralStatus.VALIDATED, snapshot.status());
        assertEquals(BigDecimal.TEN, snapshot.externalCharge());
        assertEquals(data.clock().instant(), snapshot.referralPackage().preparedAt());
        assertEquals(1, snapshot.referralPackage().documents().size());
        assertTrue(service.setExternalCharge(id, null));
        assertNull(service.getReferralSnapshot(id).externalCharge());
        assertTrue(service.preparePackage(id));
        assertTrue(service.removeDocument(id, "D008"));
        assertNull(service.getReferralSnapshot(id).referralPackage().preparedAt());
        assertFalse(service.preparePackage(id));
    }

    @Test
    void foreignAndRevokedCommandsAreDeniedBeforeDocumentLookup() {
        var foreign = session(other);
        for (var caller : List.of(foreign, service)) {
            permitted = caller == foreign;
            assertFalse(caller.setReferralReason(id, "Change"));
            assertFalse(caller.setExternalCharge(id, BigDecimal.ONE));
            assertFalse(caller.attachDocument(id, "D001"));
            assertFalse(caller.removeDocument(id, "D001"));
            assertFalse(caller.preparePackage(id));
            assertFalse(caller.validateReferral(id));
        }
        assertEquals(12, messages.size());
        assertEquals(1, messages.stream().distinct().count());
        assertEquals(0, documentRequests);
        permitted = true;
        assertNull(service.getReferralSnapshot(id).reason());
        assertFalse(service.attachDocument(null, "D001"));
        assertFalse(service.preparePackage("absent"));
    }
}
