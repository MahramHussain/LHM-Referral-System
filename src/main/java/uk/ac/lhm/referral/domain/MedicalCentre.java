package uk.ac.lhm.referral.domain;

import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

public final class MedicalCentre {
    private final String centreId;
    private final String centreName;
    private final DeliveryMode deliveryMode;
    private final BiPredicate<ReferralPackage, String> receiver;

    public MedicalCentre(String centreId, String centreName, DeliveryMode deliveryMode,
                         BiPredicate<ReferralPackage, String> receiver) {
        this.centreId = DomainValues.requireText(centreId, "centreId");
        this.centreName = DomainValues.requireText(centreName, "centreName");
        this.deliveryMode = Objects.requireNonNull(deliveryMode, "deliveryMode");
        this.receiver = Objects.requireNonNull(receiver, "receiver");
    }

    private MedicalCentre(MedicalCentre source) {
        centreId = source.centreId;
        centreName = source.centreName;
        deliveryMode = source.deliveryMode;
        receiver = null;
    }

    public String centreId() {
        return centreId;
    }

    public String centreName() {
        return centreName;
    }

    public DeliveryMode deliveryMode() {
        return deliveryMode;
    }

    /** Returns the receiver's technical acknowledgement for an active dispatch. */
    public boolean receivePackage(ReferralPackage pkg, String submissionId) {
        if (receiver == null) {
            throw new IllegalStateException("A centre snapshot cannot receive a package");
        }
        Referral referral = Objects.requireNonNull(pkg, "pkg").referral();
        if (referral.centre() != this) {
            throw new IllegalArgumentException("The package is addressed to a different centre");
        }
        Consumer<Boolean> acknowledgement = referral.claimReception(pkg, submissionId);
        boolean acknowledged = receiver.test(pkg, submissionId);
        acknowledgement.accept(acknowledged);
        return acknowledged;
    }

    MedicalCentre snapshot() {
        return new MedicalCentre(this);
    }
}
