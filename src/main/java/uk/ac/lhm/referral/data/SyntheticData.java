package uk.ac.lhm.referral.data;

import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import uk.ac.lhm.referral.domain.DeliveryMode;
import uk.ac.lhm.referral.domain.MedicalCentre;
import uk.ac.lhm.referral.domain.MedicalDocument;
import uk.ac.lhm.referral.domain.Patient;
import uk.ac.lhm.referral.domain.Practitioner;

/** One isolated set of fictional records and single-use centre replies. */
public final class SyntheticData {
    public enum Reply { ACK, REJECT, TIMEOUT }

    private final Clock clock;
    private final Map<String, Patient> patients = Map.of(
            "P001", new Patient("P001", "Synthetic patient one", true),
            "P002", new Patient("P002", "Synthetic patient two", false));
    private final Map<String, Practitioner> practitioners = Map.of(
            "PR001", new Practitioner("PR001", "Synthetic practitioner one", true),
            "PR002", new Practitioner("PR002", "Synthetic practitioner two", false));
    private final Map<String, MedicalCentre> centres;
    private final List<MedicalDocument> documents;

    public SyntheticData() {
        this(Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC),
                List.of(Reply.ACK), List.of(Reply.ACK));
    }

    public SyntheticData(Clock clock, List<Reply> web, List<Reply> legacy) {
        this.clock = Objects.requireNonNull(clock, "clock");
        centres = Map.of(
                "MC-WEB", centre("MC-WEB", DeliveryMode.WEB_SERVICE, web),
                "MC-LEGACY", centre("MC-LEGACY", DeliveryMode.LEGACY, legacy));
        Instant now = clock.instant();
        Instant boundary = now.minus(Duration.ofDays(30));
        Patient first = patient("P001");
        documents = List.of(
                new MedicalDocument("D001", "Current", first, true, now, clock),
                new MedicalDocument("D002", "Second patient", patient("P002"), true, now, clock),
                new MedicalDocument("D003", "Expired", first, true, boundary.minusNanos(1), clock),
                new MedicalDocument("D004", "Restricted", first, false, now, clock),
                // D005 is deliberately absent.
                new MedicalDocument("D006", "Unverified", first, true, null, clock),
                new MedicalDocument("D007", "Future", first, true, now.plusSeconds(1), clock),
                new MedicalDocument("D008", "Boundary", first, true, boundary, clock));
    }

    private static MedicalCentre centre(String id, DeliveryMode mode, List<Reply> replies) {
        Iterator<Reply> script = List.copyOf(replies).iterator();
        return new MedicalCentre(id, "Synthetic centre " + id, mode, (pkg, submissionId) -> {
            if (!script.hasNext()) {
                throw new IllegalStateException("No simulated reply available");
            }
            return switch (script.next()) {
                case ACK -> true;
                case REJECT -> false;
                case TIMEOUT -> throw new UncheckedIOException(new SocketTimeoutException("Simulated timeout"));
            };
        });
    }

    public Clock clock() {
        return clock;
    }

    public Patient patient(String id) {
        return id == null ? null : patients.get(id);
    }

    public Practitioner practitioner(String id) {
        return id == null ? null : practitioners.get(id);
    }

    public MedicalCentre centre(String id) {
        return id == null ? null : centres.get(id);
    }

    public List<MedicalDocument> documents() {
        return documents;
    }
}
