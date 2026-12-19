package uk.ac.lhm.referral.integration;

import java.util.List;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.domain.Patient;

import static org.junit.jupiter.api.Assertions.*;

class PatientNotificationTest {
    private final SyntheticData data = new SyntheticData();
    private final Patient patient = data.patient("P001");

    @Test
    void failedDeliveryDoesNotMarkPatientAndAllowsSeparateRetry() {
        IPatientNotification adapter = new SimulatedPatientNotification(data::patient, List.of(false, true));
        assertFalse(adapter.notifyPatient("P001", "R001"));
        assertFalse(patient.hasReceivedNotification("R001"));
        assertTrue(adapter.notifyPatient("P001", "R001"));
        assertTrue(patient.hasReceivedNotification("R001"));
        assertFalse(data.patient("P002").hasReceivedNotification("R001"));
    }

    @Test
    void freshLookupInstancesCannotRepeatDeliveryOrConsumeTheNextReply() {
        Patient another = new Patient("P001", "Same synthetic patient", true);
        var lookups = List.of(patient, another, another).iterator();
        IPatientNotification adapter = new SimulatedPatientNotification(
                id -> lookups.next(), List.of(true, true));
        assertTrue(adapter.notifyPatient("P001", "R001"));
        assertFalse(adapter.notifyPatient("P001", " R001 "));
        assertTrue(patient.hasReceivedNotification("R001"));
        assertFalse(another.hasReceivedNotification("R001"));
        assertTrue(adapter.notifyPatient("P001", "R002"));
        assertTrue(another.hasReceivedNotification("R002"));
    }

    @Test
    void successfulDeliveryIsScopedToBothIdentifiers() {
        Patient second = new Patient("P002", "Another synthetic patient", true);
        IPatientNotification adapter = new SimulatedPatientNotification(
                id -> id.equals("P001") ? patient : second, List.of(true, true));
        assertTrue(adapter.notifyPatient("P001", "R001"));
        assertTrue(adapter.notifyPatient("P002", "R001"));
        assertTrue(second.hasReceivedNotification("R001"));
    }

    @Test
    void duplicateDoesNotConsumeAnotherReply() {
        IPatientNotification adapter = new SimulatedPatientNotification(data::patient, List.of(true, true));
        assertTrue(adapter.notifyPatient("P001", "R001"));
        assertFalse(adapter.notifyPatient("P001", "R001"));
        assertFalse(adapter.notifyPatient("P001", " R001 "));
        assertTrue(adapter.notifyPatient("P001", "R002"));
        assertTrue(patient.hasReceivedNotification("R002"));
        assertFalse(adapter.notifyPatient("P001", "R003"));
        assertFalse(patient.hasReceivedNotification("R003"));
    }

    @Test
    void invalidMissingAndDisabledRecipientsLeaveScriptUntouched() {
        IPatientNotification adapter = new SimulatedPatientNotification(data::patient, List.of(true));
        assertFalse(adapter.notifyPatient(null, "R001"));
        assertFalse(adapter.notifyPatient(" ", "R001"));
        assertFalse(adapter.notifyPatient("P001", null));
        assertFalse(adapter.notifyPatient("P001", " "));
        assertFalse(adapter.notifyPatient("missing", "R001"));
        assertFalse(adapter.notifyPatient("P002", "R001"));
        assertFalse(data.patient("P002").hasReceivedNotification("R001"));
        assertFalse(patient.hasReceivedNotification("R001"));
        assertTrue(adapter.notifyPatient("P001", "R001"));
    }

    @Test
    void lookupMustResolveTheRequestedPatient() {
        IPatientNotification adapter = new SimulatedPatientNotification(id -> patient, List.of(true));
        assertFalse(adapter.notifyPatient("P002", "R001"));
        assertFalse(patient.hasReceivedNotification("R001"));
        assertTrue(adapter.notifyPatient("P001", "R001"));
    }
}
