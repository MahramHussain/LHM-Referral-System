package uk.ac.lhm.referral.data;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalDocument;

import static org.junit.jupiter.api.Assertions.*;

class SyntheticDataTest {
    @Test
    void seedsKnownIdentitiesAndRoutesOnly() {
        SyntheticData data = new SyntheticData();
        assertEquals(Instant.parse("2026-11-29T12:00:00Z"), data.clock().instant());
        assertTrue(data.patient("P001").notificationEnabled());
        assertFalse(data.patient("P002").notificationEnabled());
        assertTrue(data.practitioner("PR001").isAuthorised());
        assertFalse(data.practitioner("PR002").isAuthorised());
        assertEquals(DeliveryMode.WEB_SERVICE, data.centre("MC-WEB").deliveryMode());
        assertEquals(DeliveryMode.LEGACY, data.centre("MC-LEGACY").deliveryMode());
        assertNull(data.patient("missing"));
        assertNull(data.practitioner("missing"));
        assertNull(data.centre("missing"));
    }

    @Test
    void documentsAreOrderedUniqueAndOwnedByTheSeedPatients() {
        SyntheticData data = new SyntheticData();
        assertEquals(List.of("D001", "D002", "D003", "D004", "D006", "D007", "D008"),
                data.documents().stream().map(MedicalDocument::documentId).toList());
        for (MedicalDocument doc : data.documents()) {
            assertSame(data.patient(doc.documentId().equals("D002") ? "P002" : "P001"), doc.patient());
        }
        assertThrows(UnsupportedOperationException.class, () -> data.documents().clear());
    }

    @Test
    void independentFixturesDoNotShareNotificationsOrCentres() {
        SyntheticData first = new SyntheticData();
        SyntheticData second = new SyntheticData();
        first.patient("P001").receiveNotification("R001");
        assertFalse(second.patient("P001").hasReceivedNotification("R001"));
        assertNotSame(first.centre("MC-WEB"), second.centre("MC-WEB"));
    }
}
