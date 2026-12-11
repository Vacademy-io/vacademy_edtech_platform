package vacademy.io.admin_core_service.features.applications.entity;

import java.util.Set;

/** Where one choice on an application stands. */
public enum Decision {
    PENDING,
    OFFERED,
    WAITLISTED,
    NOT_SELECTED,
    ACCEPTED,
    /** The family said no to the offer. */
    DECLINED,
    /** Given up because another choice was taken. */
    RELEASED,
    ENROLLED;

    /** What staff may set from the merit list; the rest follow from the family's answer or the enrolment. */
    public static final Set<Decision> BY_STAFF = Set.of(PENDING, OFFERED, WAITLISTED, NOT_SELECTED);

    /** Taken or given up: no longer something to decide. */
    public boolean isFinal() {
        return this == ACCEPTED || this == ENROLLED || this == RELEASED;
    }
}
