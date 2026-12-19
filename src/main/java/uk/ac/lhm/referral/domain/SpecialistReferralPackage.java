package uk.ac.lhm.referral.domain;

import java.util.Objects;

public final class SpecialistReferralPackage extends ReferralPackage {
    private final String specialty;

    public SpecialistReferralPackage(String packageId, Referral referral, String specialty) {
        super(packageId, referral);
        this.specialty = Objects.requireNonNull(specialty, "specialty").strip();
    }

    private SpecialistReferralPackage(Referral referralView, SpecialistReferralPackage source) {
        super(referralView, source);
        specialty = source.specialty;
    }

    public String specialty() {
        return specialty;
    }

    @Override
    public boolean prepare() {
        if (specialty.isBlank()) {
            referral().requireEditablePackage(this);
            referral().invalidateReadiness();
            return false;
        }
        return super.prepare();
    }

    @Override
    SpecialistReferralPackage snapshotFor(Referral referralView) {
        return new SpecialistReferralPackage(referralView, this);
    }
}
