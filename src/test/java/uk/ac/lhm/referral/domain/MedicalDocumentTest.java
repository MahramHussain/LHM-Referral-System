package uk.ac.lhm.referral.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MedicalDocumentTest {
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final Patient patient = new Patient("P001", "Synthetic patient", true);

    @Test
    void hasExactlyOnePatientAndSeparatesSharingFromOwnership() {
        MedicalDocument document = document(true, NOW);
        assertSame(patient, document.patient());
        assertTrue(document.belongsTo("P001"));
        assertFalse(document.belongsTo("P002"));
        assertFalse(document.belongsTo(null));
        assertTrue(document.isShareable());
        assertFalse(document(false, NOW).isShareable());
    }

    @Test
    void acceptsBothEndsOfTheFreshnessWindow() {
        assertTrue(document(true, NOW.minus(Duration.ofDays(30))).isCurrent());
        assertTrue(document(true, NOW).isCurrent());
    }

    @Test
    void rejectsStaleFutureAndMissingVerification() {
        Instant boundary = NOW.minus(Duration.ofDays(30));
        assertFalse(document(true, boundary.minusNanos(1)).isCurrent());
        assertFalse(document(true, NOW.plusNanos(1)).isCurrent());
        assertFalse(document(true, null).isCurrent());
    }

    @Test
    void requiresDocumentIdentityTitlePatientAndClock() {
        assertThrows(IllegalArgumentException.class,
                () -> new MedicalDocument(" ", "Report", patient, true, NOW, CLOCK));
        assertThrows(IllegalArgumentException.class,
                () -> new MedicalDocument("D001", " ", patient, true, NOW, CLOCK));
        assertThrows(NullPointerException.class,
                () -> new MedicalDocument("D001", "Report", null, true, NOW, CLOCK));
        assertThrows(NullPointerException.class,
                () -> new MedicalDocument("D001", "Report", patient, true, NOW, null));
    }

    private MedicalDocument document(boolean shareAuthorised, Instant lastVerified) {
        return new MedicalDocument("D001", "Synthetic report", patient, shareAuthorised, lastVerified, CLOCK);
    }
}
