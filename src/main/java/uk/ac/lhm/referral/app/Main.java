package uk.ac.lhm.referral.app;

import java.io.PrintStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ReferralStatus;
import uk.ac.lhm.referral.domain.SpecialistReferralPackage;
import uk.ac.lhm.referral.domain.TransmissionOutcome;
import uk.ac.lhm.referral.domain.TransmissionReceipt;
import uk.ac.lhm.referral.domain.TransmissionResolution;
import uk.ac.lhm.referral.integration.InMemoryClinicalDocumentAccess;
import uk.ac.lhm.referral.integration.LegacySystemGateway;
import uk.ac.lhm.referral.integration.SimulatedPatientNotification;
import uk.ac.lhm.referral.integration.SimulatedTransmissionReconciliation;
import uk.ac.lhm.referral.integration.WebServiceGateway;
import uk.ac.lhm.referral.service.ReferralManagementSystem;
import uk.ac.lhm.referral.service.ReferralRegistry;
import uk.ac.lhm.referral.service.ReferralWorkflowException;

import static uk.ac.lhm.referral.data.SyntheticData.Reply.*;
import static uk.ac.lhm.referral.domain.TransmissionOutcome.*;

/** Deterministic practitioner commands for UC-01. Each run owns one application registry. */
public final class Main {
    private static final String WEB = "MC-WEB";
    private static final String LEGACY = "MC-LEGACY";
    private static final String DENIED = "Request unavailable or not authorised.";
    private static final String NOT_VALIDATED = "Prepare and validate before submission.";
    private static final String UNRESOLVED = "Reconcile the uncertain attempt before retrying.";
    private static final String ALREADY_CONFIRMED = "Transmission already confirmed.";
    private final PrintStream out;
    private final SyntheticData data;
    private final ReferralRegistry registry;
    private final ReferralManagementSystem service;

    public static void main(String[] args) {
        try {
            run(System.out, fixtures());
        } catch (RuntimeException unexpected) {
            System.err.println("Demo stopped. Unexpected result in the current scenario.");
            System.exit(1);
        }
    }

    static SyntheticData fixtures() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC);
        // Web scenarios 01, 03, 06, 07, 08 (two attempts), 11, 12. Legacy 02, 04, 09, 10.
        return new SyntheticData(clock, List.of(ACK, ACK, ACK, ACK, REJECT, ACK, ACK, ACK),
                List.of(ACK, ACK, TIMEOUT, TIMEOUT, ACK));
    }

    private Main(PrintStream out, SyntheticData data) {
        this.out = out;
        this.data = data;
        registry = new ReferralRegistry(data.clock(), data::patient, data::centre);
        service = session("PR001");
    }

    private ReferralManagementSystem session(String practitioner) {
        var reconciliation = new SimulatedTransmissionReconciliation(List.of(
                new TransmissionResolution(LEGACY, "R008", "S009", CONFIRMED),
                new TransmissionResolution(LEGACY, "R009", "S010", FAILED)));
        // Nine enabled confirmations precede the failed notification and its separate retry.
        var notifications = new SimulatedPatientNotification(data::patient,
                List.of(true, true, true, true, true, true, true, true, true, false, true));
        return new ReferralManagementSystem(registry, data.practitioner(practitioner),
                (pr, patient) -> pr.practitionerId().equals("PR001")
                        && List.of("P001", "P002").contains(patient.patientId()),
                (pr, patient) -> new InMemoryClinicalDocumentAccess(pr, patient, data.documents()),
                Map.of(DeliveryMode.WEB_SERVICE, new WebServiceGateway("synthetic-web"),
                        DeliveryMode.LEGACY, new LegacySystemGateway("synthetic-legacy")),
                reconciliation, notifications, out::println);
    }

    static void run(PrintStream out, SyntheticData data) {
        new Main(out, data).demonstrate();
    }

    private void demonstrate() {
        out.println("UC-01 | Simulated services and synthetic records");
        out.println("Confirmation is technical only. Clinical acceptance is separate.");
        success("01", WEB, false);
        success("02", LEGACY, false);
        success("03", WEB, true);
        success("04", LEGACY, true);
        rejectedInitiation();
        rejectedDocuments();
        incompleteReferral();
        failedTransmission();
        timeout("09", CONFIRMED);
        timeout("10", FAILED);
        notifications();
    }

    private static void check(boolean expected) {
        if (!expected) {
            throw new IllegalStateException("Unexpected workflow result");
        }
    }

    static void expectRejection(PrintStream out, String expected, Runnable command) {
        try {
            command.run();
        } catch (ReferralWorkflowException rejected) {
            if (!expected.equals(rejected.getMessage())) {
                throw new IllegalStateException("Unexpected rejection reason");
            }
            out.println(rejected.getMessage());
            return;
        }
        throw new IllegalStateException("Expected rejection");
    }

    private String start(String patient, String centre, boolean specialist) {
        Referral draft = specialist
                ? service.initiateSpecialistReferral(patient, "PR001", centre, "Synthetic specialty")
                : service.initiateReferral(patient, "PR001", centre);
        boolean specialised = draft.referralPackage() instanceof SpecialistReferralPackage;
        check(specialised == specialist && draft.centre().centreId().equals(centre));
        out.println(draft.referralId() + " " + (specialised ? "Specialist" : "Standard")
                + " " + draft.centre().deliveryMode());
        var history = service.reviewMedicalHistory(patient);
        check(!history.isEmpty());
        out.println("History reviewed for " + draft.patient().patientId());
        return draft.referralId();
    }

    private void prepare(String id) {
        check(service.setReferralReason(id, "Synthetic reason"));
        check(service.preparePackage(id));
        check(service.validateReferral(id));
        state(id, ReferralStatus.VALIDATED, 0);
    }

    private String ready(String patient, String centre, boolean specialist) {
        String id = start(patient, centre, specialist);
        check(service.attachDocument(id, patient.equals("P001") ? "D001" : "D002"));
        prepare(id);
        return id;
    }

    private Referral state(String id, ReferralStatus expected, int count) {
        Referral view = service.getReferralSnapshot(id);
        out.println(id + " status=" + view.status() + " receipts=" + view.receipts().size());
        check(view.status() == expected && view.receipts().size() == count);
        return view;
    }

    private TransmissionReceipt send(String id, TransmissionOutcome expected, int attempt) {
        var receipt = service.submitReferral(id);
        out.println("Attempt " + receipt.attemptNo() + " " + receipt.submissionId() + " " + receipt.outcome());
        check(receipt.outcome() == expected && receipt.attemptNo() == attempt);
        var view = state(id, ReferralStatus.valueOf(expected.name()), attempt);
        check(view.receipts().get(attempt - 1) == receipt);
        return receipt;
    }

    private void success(String number, String centre, boolean specialist) {
        out.println("\nDEMO-" + number + " | Successful referral");
        String id = ready("P001", centre, specialist);
        send(id, CONFIRMED, 1);
        delivered(id);
    }

    private void delivered(String id) {
        check(data.patient("P001").hasReceivedNotification(id));
        out.println("Notification delivered");
    }

    private void rejectedInitiation() {
        out.println("\nDEMO-05 | A1 Unauthorised practitioner, invalid patient and invalid destination");
        var denied = session("PR002");
        expectRejection(out, DENIED, () -> denied.initiateReferral("P001", "PR002", WEB));
        expectRejection(out, DENIED, () -> service.initiateReferral("missing", "PR001", WEB));
        expectRejection(out, DENIED, () -> service.initiateReferral("P001", "PR001", "missing"));
    }

    private void rejectedDocuments() {
        out.println("\nDEMO-06 | A2 Exclude unavailable, stale or restricted evidence");
        String id = start("P001", WEB, false);
        for (String document : List.of("D005", "D002", "D003", "D004")) {
            check(!service.attachDocument(id, document));
        }
        check(state(id, ReferralStatus.DRAFT, 0).referralPackage().documents().isEmpty());
        check(service.attachDocument(id, "D001"));
        prepare(id);
        send(id, CONFIRMED, 1);
        delivered(id);
    }

    private void incompleteReferral() {
        out.println("\nDEMO-07 | A3 Correct missing evidence and reason");
        String id = start("P001", WEB, false);
        check(!service.preparePackage(id));
        check(service.attachDocument(id, "D001"));
        check(service.preparePackage(id));
        check(!service.validateReferral(id));
        expectRejection(out, NOT_VALIDATED, () -> service.submitReferral(id));
        state(id, ReferralStatus.PREPARED, 0);
        prepare(id);
        send(id, CONFIRMED, 1);
        delivered(id);
    }

    private void failedTransmission() {
        out.println("\nDEMO-08 | A4 Definite failure and controlled retry");
        String id = ready("P001", WEB, false);
        var first = send(id, FAILED, 1);
        retry(id, first);
    }

    private void retry(String id, TransmissionReceipt first) {
        expectRejection(out, NOT_VALIDATED, () -> service.submitReferral(id));
        state(id, ReferralStatus.FAILED, 1);
        out.println("Practitioner requests retry after revalidation");
        check(service.validateReferral(id));
        var second = send(id, CONFIRMED, 2);
        check(!first.submissionId().equals(second.submissionId()));
        check(service.getReferralSnapshot(id).receipts().equals(List.of(first, second)));
        delivered(id);
    }

    private void timeout(String number, TransmissionOutcome expected) {
        out.println("\nDEMO-" + number + " | A5 Timeout and destination reconciliation");
        String id = ready("P001", LEGACY, false);
        var original = send(id, UNKNOWN, 1);
        expectRejection(out, UNRESOLVED, () -> service.submitReferral(id));
        state(id, ReferralStatus.UNKNOWN, 1);
        var result = service.reconcileReferral(id, original.submissionId());
        out.println("Resolution " + original.submissionId() + " " + result);
        check(result == expected);
        var view = state(id, ReferralStatus.valueOf(result.name()), 1);
        check(view.receipts().get(0) == original && original.outcome() == UNKNOWN);
        check(view.resolutions().size() == 1 && view.effectiveOutcome() == result);
        if (result == FAILED) {
            retry(id, original);
        } else {
            expectRejection(out, ALREADY_CONFIRMED, () -> service.submitReferral(id));
            state(id, ReferralStatus.CONFIRMED, 1);
            delivered(id);
        }
    }

    private void notifications() {
        out.println("\nDEMO-11 | A6 Preference disabled");
        String disabled = ready("P002", WEB, false);
        send(disabled, CONFIRMED, 1);
        check(!data.patient("P002").notificationEnabled()
                && !data.patient("P002").hasReceivedNotification(disabled));
        out.println("Notification disabled");

        out.println("\nDEMO-12 | A6 Independent notification retry");
        String id = ready("P001", WEB, false);
        var receipt = send(id, CONFIRMED, 1);
        check(!data.patient("P001").hasReceivedNotification(id));
        check(service.notifyPatient(id) && data.patient("P001").hasReceivedNotification(id));
        out.println("Notification retry delivered");
        check(state(id, ReferralStatus.CONFIRMED, 1).receipts().get(0) == receipt);
    }
}
