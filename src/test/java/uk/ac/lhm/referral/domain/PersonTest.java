package uk.ac.lhm.referral.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PersonTest {
    @Test
    void sharesNameThroughPersonAndKeepsDistinctRoleIdentity() {
        Patient patient = new Patient("P001", "Synthetic patient", true);
        Practitioner practitioner = new Practitioner("PR001", "Synthetic practitioner", true);
        Person patientAsPerson = patient;
        Person practitionerAsPerson = practitioner;

        assertEquals("Synthetic patient", patientAsPerson.name());
        assertEquals("Synthetic practitioner", practitionerAsPerson.name());
        assertEquals("P001", patient.patientId());
        assertEquals("PR001", practitioner.practitionerId());
        assertTrue(practitioner.isAuthorised());
        assertFalse(new Practitioner("PR002", "Other practitioner", false).isAuthorised());
    }

    @Test
    void rejectsBlankIdentityOrName() {
        assertThrows(IllegalArgumentException.class, () -> new Patient(" ", "Synthetic patient", false));
        assertThrows(IllegalArgumentException.class, () -> new Practitioner(null, "Practitioner", true));
        assertThrows(IllegalArgumentException.class, () -> new Patient("P001", " ", false));
    }

    @Test
    void recordsNotificationInTheDomainRecipient() {
        Patient patient = new Patient("P001", "Synthetic patient", true);
        assertTrue(patient.notificationEnabled());
        assertFalse(patient.hasReceivedNotification("R001"));
        patient.receiveNotification("R001");
        assertTrue(patient.hasReceivedNotification("R001"));
        assertFalse(patient.hasReceivedNotification("R002"));
        assertFalse(new Patient("P002", "Other patient", false).notificationEnabled());
    }
}
