package uk.ac.lhm.referral.app;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import uk.ac.lhm.referral.data.SyntheticData;
import uk.ac.lhm.referral.service.ReferralWorkflowException;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class MainTest {
    private String demo() {
        var bytes = new ByteArrayOutputStream();
        Main.run(new PrintStream(bytes, true, UTF_8), Main.fixtures());
        return bytes.toString(UTF_8);
    }

    private final String[] scenarios = demo().split("DEMO-");

    private String scenario(int number) {
        return scenarios[number];
    }

    @Test
    void repeatableRunHasTwelveNamedScenariosAndSafeOutput() {
        String output = demo();
        assertEquals(output, demo());
        assertEquals(13, output.split("DEMO-").length);
        assertTrue(output.contains("Simulated"));
        assertTrue(output.contains("Clinical acceptance is separate"));
        for (String hidden : List.of("Synthetic patient", "Synthetic practitioner", "Synthetic reason",
                "D002", "D005", "Exception", "synthetic-web", "synthetic-legacy")) {
            assertFalse(output.contains(hidden), hidden);
        }
    }

    @Test
    void showsEveryPackageAndRouteWithUniqueSubmissionIds() {
        assertTrue(scenario(1).contains("Standard WEB_SERVICE"));
        assertTrue(scenario(2).contains("Standard LEGACY"));
        assertTrue(scenario(3).contains("Specialist WEB_SERVICE"));
        assertTrue(scenario(4).contains("Specialist LEGACY"));
        var attempts = demo().lines().filter(line -> line.startsWith("Attempt ")).toList();
        assertEquals(13, attempts.size());
        for (int i = 0; i < attempts.size(); i++) {
            assertEquals(String.format(Locale.ROOT, "S%03d", i + 1), attempts.get(i).split(" ")[2]);
        }
    }

    @Test
    void rejectedRequestsNeverCreateAttemptsAndCorrectionsRecover() {
        assertFalse(scenario(5).contains("Attempt "));
        assertEquals(3, scenario(5).lines().filter(line -> line.contains("not authorised")).count());
        assertRecovery(6, "R005", "DRAFT", "S005", List.of(
                "Document unavailable.",
                "Document unavailable.",
                "Document verification is not current.",
                "Document sharing is not authorised."));
        assertRecovery(7, "R006", "PREPARED", "S006", List.of(
                "Check required evidence and package details.",
                "Check the reason and prepare current evidence before validation.",
                "Prepare and validate before submission."));
    }

    private void assertRecovery(int number, String id, String rejectedState, String submission,
                                List<String> diagnostics) {
        List<String> lines = scenario(number).lines().toList();
        int rejected = lines.indexOf(id + " status=" + rejectedState + " receipts=0");
        assertTrue(rejected >= diagnostics.size(), "Missing rejection state in scenario " + number);
        assertEquals(diagnostics, lines.subList(rejected - diagnostics.size(), rejected));
        int validated = lines.indexOf(id + " status=VALIDATED receipts=0");
        String attempt = "Attempt 1 " + submission + " CONFIRMED";
        assertEquals(List.of(attempt), lines.stream().filter(line -> line.startsWith("Attempt ")).toList());
        assertTrue(rejected < validated && validated < lines.indexOf(attempt));
        assertTrue(lines.indexOf(attempt) < lines.indexOf(id + " status=CONFIRMED receipts=1"));
    }

    @Test
    void wrongRejectionStopsTheScenarioWithoutPrintingTheUnexpectedDiagnostic() {
        var bytes = new ByteArrayOutputStream();
        var output = new PrintStream(bytes, true, UTF_8);
        assertThrows(IllegalStateException.class, () ->
                Main.expectRejection(output, "Reconcile the uncertain attempt before retrying.", () -> {
                    throw new ReferralWorkflowException("Request unavailable or not authorised.");
                }));
        assertEquals("", bytes.toString(UTF_8));
    }

    @Test
    void preservesAttemptsAndDistinguishesBothResolutions() {
        assertTrue(scenario(8).contains("Attempt 1 S007 FAILED"));
        assertTrue(scenario(8).contains("Attempt 2 S008 CONFIRMED"));
        for (int n : List.of(9, 10)) {
            assertTrue(scenario(n).contains("Reconcile the uncertain attempt"));
            assertTrue(scenario(n).contains("UNKNOWN"));
        }
        assertTrue(scenario(9).contains("Resolution S009 CONFIRMED"));
        assertFalse(scenario(9).contains("Attempt 2"));
        assertTrue(scenario(10).contains("Resolution S010 FAILED"));
        assertTrue(scenario(10).contains("Attempt 2 S011 CONFIRMED"));
    }

    @Test
    void disabledAndRetriedNotificationsPreserveDelivery() {
        assertTrue(scenario(11).contains("Notification disabled"));
        assertTrue(scenario(12).contains("Notification failed"));
        assertTrue(scenario(12).contains("Notification retry delivered"));
        assertEquals(1, scenario(12).lines().filter(s -> s.startsWith("Attempt ")).count());
    }

    @Test
    void unexpectedDestinationReplyStopsTheRun() {
        var bytes = new ByteArrayOutputStream();
        var data = new SyntheticData(Main.fixtures().clock(), List.of(SyntheticData.Reply.REJECT), List.of());
        assertThrows(IllegalStateException.class, () -> Main.run(new PrintStream(bytes), data));
        assertFalse(bytes.toString(UTF_8).contains("DEMO-02"));
    }
}
