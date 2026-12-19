package uk.ac.lhm.referral.service;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.ModeSpecificExchange;
import uk.ac.lhm.referral.domain.Patient;
import uk.ac.lhm.referral.domain.Practitioner;
import uk.ac.lhm.referral.domain.Referral;
import uk.ac.lhm.referral.domain.ScriptedExchange;
import uk.ac.lhm.referral.domain.SpecialistReferralPackage;
import uk.ac.lhm.referral.domain.TransmissionReceipt;
import uk.ac.lhm.referral.integration.IClinicalDocumentAccess;
import uk.ac.lhm.referral.integration.IPatientNotification;
import uk.ac.lhm.referral.integration.ITransmissionReconciliation;
import uk.ac.lhm.referral.integration.InMemoryClinicalDocumentAccess;
import uk.ac.lhm.referral.integration.LegacySystemGateway;
import uk.ac.lhm.referral.integration.WebServiceGateway;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowFixture {
    final SyntheticData data = new SyntheticData();
    final Practitioner owner = data.practitioner("PR001");
    final Practitioner other = new Practitioner("PR003", "Other synthetic practitioner", true);
    final List<String> messages = new ArrayList<>();
    final List<String> calls = new ArrayList<>();
    final Map<DeliveryMode, ModeSpecificExchange> routes = new EnumMap<>(DeliveryMode.class);
    ReferralRegistry registry = new ReferralRegistry(data.clock(), data::patient, data::centre);
    List<MedicalDocument> records = data.documents();
    boolean permitted = true;
    int documentRequests;
    BiFunction<Practitioner, Patient, IClinicalDocumentAccess> documents = (pr, patient) -> {
        documentRequests++;
        return new InMemoryClinicalDocumentAccess(pr, patient, records);
    };
    IPatientNotification notification;
    ITransmissionReconciliation resolver = (centre, referral, submission) -> null;
    Consumer<String> diagnostics = messages::add;
    final List<TransmissionReceipt> returned = new ArrayList<>();

    WorkflowFixture() {
        recordCalls(new WebServiceGateway("synthetic-web"));
        recordCalls(new LegacySystemGateway("synthetic-legacy"));
    }

    private void recordCalls(ModeSpecificExchange gateway) {
        routes.put(gateway.deliveryMode(), new ScriptedExchange(gateway.deliveryMode(), (pkg, centre, id) -> {
            calls.add(centre.centreId() + "/" + id);
            TransmissionReceipt receipt = gateway.transmit(pkg, centre, id);
            returned.add(receipt);
            return receipt;
        }));
    }

    String ready(ReferralManagementSystem service, String centre, boolean specialist) {
        Referral draft = specialist
                ? service.initiateSpecialistReferral("P001", "PR001", centre, "Test specialty")
                : service.initiateReferral("P001", "PR001", centre);
        String id = draft.referralId();
        assertEquals(specialist, draft.referralPackage() instanceof SpecialistReferralPackage);
        assertTrue(service.reviewMedicalHistory("P001").stream().anyMatch(d -> d.documentId().equals("D001")));
        assertTrue(service.setReferralReason(id, "Synthetic reason"));
        assertTrue(service.attachDocument(id, "D001"));
        assertTrue(service.preparePackage(id));
        assertTrue(service.validateReferral(id));
        return id;
    }

    ReferralManagementSystem session(Practitioner practitioner) {
        return new ReferralManagementSystem(registry, practitioner, (pr, patient) -> permitted,
                documents, routes, resolver, notification, diagnostics);
    }
}
