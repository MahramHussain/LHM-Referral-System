package uk.ac.lhm.referral.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.data.SyntheticData.Reply;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.PackageStatus;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.ScriptedExchange;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionResolution;

import static org.junit.jupiter.api.Assertions.*;

class ReferralContractTest extends WorkflowFixture {
    @Test
    void selectionsFollowAttachmentOrderIncludingAfterDuplicateRejection() {
        var service = session(owner);
        String id = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        service.reviewMedicalHistory("P001");

        assertTrue(service.attachDocument(id, "D008"));
        assertTrue(service.attachDocument(id, "D001"));
        assertEquals(List.of("D008", "D001"), selectedIds(service.getReferralSnapshot(id)));
        assertFalse(service.attachDocument(id, "D008"));
        assertEquals(List.of("D008", "D001"), selectedIds(service.getReferralSnapshot(id)));
        assertTrue(calls.isEmpty());
    }

    @Test
    void removingMiddleSelectionPreservesSurvivorIdentityAndOrder() {
        records = new ArrayList<>(records);
        records.add(new MedicalDocument("D009", "Additional report", data.patient("P001"),
                true, data.clock().instant(), data.clock()));
        var service = session(owner);
        String id = service.initiateReferral("P001", "PR001", "MC-WEB").referralId();
        service.reviewMedicalHistory("P001");
        for (String key : List.of("D009", "D001", "D008")) {
            assertTrue(service.attachDocument(id, key));
        }
        assertTrue(service.preparePackage(id));
        // Live references are needed only here. Every public snapshot copies its documents.
        var pkg = registry.find(id).referralPackage();
        var before = pkg.documents();

        assertTrue(service.removeDocument(id, "D001"));

        assertEquals(List.of("D009", "D008"), selectedIds(service.getReferralSnapshot(id)));
        assertSame(before.get(0), pkg.documents().get(0));
        assertSame(before.get(2), pkg.documents().get(1));
        assertNull(pkg.preparedAt());
        assertEquals(PackageStatus.DRAFT, pkg.status());
        assertTrue(calls.isEmpty());
    }

    @Test
    void zeroChargeIsDistinctFromAbsenceAndClearsReadiness() {
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        Referral before = service.getReferralSnapshot(id);
        assertNull(before.externalCharge());

        assertTrue(service.setExternalCharge(id, BigDecimal.ZERO));

        Referral after = service.getReferralSnapshot(id);
        assertEquals(0, BigDecimal.ZERO.compareTo(after.externalCharge()));
        assertEquals(ReferralStatus.DRAFT, after.status());
        assertNull(after.referralPackage().preparedAt());
        assertEquals(before.reason(), after.reason());
        assertEquals(selectedIds(before), selectedIds(after));
        assertFalse(service.validateReferral(id));
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        assertTrue(calls.isEmpty());
    }

    @Test
    void nestedSubmissionCannotConsumeTheNextRegistryKey() {
        var nested = session(owner);
        String second = ready(nested, "MC-LEGACY", false);
        var web = routes.get(DeliveryMode.WEB_SERVICE);
        routes.put(DeliveryMode.WEB_SERVICE, new ScriptedExchange(DeliveryMode.WEB_SERVICE,
                (pkg, centre, key) -> {
                    assertThrows(ReferralWorkflowException.class, () -> nested.submitReferral(second));
                    assertTrue(nested.getReferralSnapshot(second).receipts().isEmpty());
                    assertTrue(calls.isEmpty());
                    return web.transmit(pkg, centre, key);
                }));
        var outer = session(owner);
        String first = ready(outer, "MC-WEB", true);

        var receipt = outer.submitReferral(first);

        assertTrue(receipt.isSuccessful());
        assertEquals("S001", receipt.submissionId());
        assertEquals(List.of(receipt), outer.getReferralSnapshot(first).receipts());
        var next = nested.submitReferral(second);
        assertTrue(next.isSuccessful());
        assertEquals("S002", next.submissionId());
        assertEquals(1, next.attemptNo());
        assertEquals(List.of("MC-WEB/S001", "MC-LEGACY/S002"), calls);
    }

    @Test
    void missingDestinationSkipsReconciliationUntilRestored() {
        var script = new SyntheticData(data.clock(), List.of(Reply.TIMEOUT), List.of());
        var available = new AtomicBoolean(true);
        registry = new ReferralRegistry(data.clock(), data::patient,
                key -> available.get() ? script.centre(key) : null);
        var lookups = new AtomicInteger();
        resolver = (centre, referral, submission) -> {
            lookups.incrementAndGet();
            return new TransmissionResolution(centre, referral, submission, TransmissionOutcome.CONFIRMED);
        };
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        var original = service.submitReferral(id);
        assertEquals(TransmissionOutcome.UNKNOWN, original.outcome());

        available.set(false);
        assertEquals(TransmissionOutcome.UNKNOWN, service.reconcileReferral(id, original.submissionId()));
        assertEquals(0, lookups.get());
        assertTrue(service.getReferralSnapshot(id).resolutions().isEmpty());
        assertThrows(ReferralWorkflowException.class, () -> service.submitReferral(id));

        available.set(true);
        assertEquals(TransmissionOutcome.CONFIRMED, service.reconcileReferral(id, original.submissionId()));
        assertEquals(1, lookups.get());
        assertEquals(List.of(original), service.getReferralSnapshot(id).receipts());
        assertEquals(List.of("MC-WEB/S001"), calls);
    }

    @Test
    void eachRejectedEditPreservesRevalidatedFailureAndItsHistory() {
        var script = new SyntheticData(data.clock(), List.of(Reply.REJECT), List.of());
        registry = new ReferralRegistry(data.clock(), data::patient, script::centre);
        var service = session(owner);
        String id = ready(service, "MC-WEB", false);
        assertEquals(TransmissionOutcome.FAILED, service.submitReferral(id).outcome());
        assertTrue(service.setExternalCharge(id, BigDecimal.TEN));
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        Referral before = service.getReferralSnapshot(id);
        messages.clear();

        assertFalse(service.attachDocument(id, "D001"));
        assertUnchanged(before, service.getReferralSnapshot(id));
        assertFalse(service.removeDocument(id, "absent"));
        assertUnchanged(before, service.getReferralSnapshot(id));
        assertFalse(service.setReferralReason(id, " "));
        assertUnchanged(before, service.getReferralSnapshot(id));
        assertFalse(service.setExternalCharge(id, BigDecimal.ONE.negate()));
        assertUnchanged(before, service.getReferralSnapshot(id));
        assertEquals(4, messages.size());
        assertEquals(List.of("MC-WEB/S001"), calls);
        assertTrue(registry.historyReviewed(id));
    }

    private static List<String> selectedIds(Referral view) {
        return view.referralPackage().documents().stream().map(MedicalDocument::documentId).toList();
    }

    private static void assertUnchanged(Referral before, Referral after) {
        assertEquals(ReferralStatus.VALIDATED, after.status());
        assertEquals(TransmissionOutcome.FAILED, after.effectiveOutcome());
        assertEquals(before.reason(), after.reason());
        assertEquals(before.externalCharge(), after.externalCharge());
        assertEquals(before.referralPackage().packageId(), after.referralPackage().packageId());
        assertEquals(before.referralPackage().status(), after.referralPackage().status());
        assertEquals(before.referralPackage().preparedAt(), after.referralPackage().preparedAt());
        assertEquals(selectedIds(before), selectedIds(after));
        assertEquals(before.receipts(), after.receipts());
        assertEquals(before.resolutions(), after.resolutions());
    }
}
