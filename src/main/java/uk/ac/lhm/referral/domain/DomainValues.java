package uk.ac.lhm.referral.domain;

final class DomainValues {
    private DomainValues() {
    }

    static String requireText(String value, String field) {
        String trimmed = value == null ? null : value.trim();
        if (trimmed == null || trimmed.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return trimmed;
    }

    static String requireSubmissionId(String value) {
        // The caller, reservation and receipt must all use the same key.
        if (!requireText(value, "submissionId").equals(value)) {
            throw new IllegalArgumentException("Submission ID must already be trimmed");
        }
        return value;
    }
}
