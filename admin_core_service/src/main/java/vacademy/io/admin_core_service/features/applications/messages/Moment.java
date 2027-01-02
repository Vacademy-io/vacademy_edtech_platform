package vacademy.io.admin_core_service.features.applications.messages;

/** When a message goes. */
public enum Moment {
    /** Enquired and has not applied: sent one after another until they do. */
    INVITE,
    /** A step is waiting on the family: when it opens, or some days later if it still is. */
    STEP,
    /** A place was offered and staff chose to tell the family. */
    OFFER,
    /** Some days before an offer runs out. */
    OFFER_EXPIRING,
    /** Everything is done. */
    ADMITTED
}
