package vacademy.io.admin_core_service.features.learner.service;

/**
 * Filled by one enrol call with the account that its learner create-or-get call created, if it
 * created one. auth-service sends a password with the answer to that call only for an account it
 * created there, and the note is written from that answer alone: nothing a request carries sets
 * it. It stays empty for an account that was found, for an account the request named by its id
 * and for a payment confirmation.
 */
public class EnrollAccountOrigin {

    private String createdUserId;

    /** Only the enrol service writes the note. */
    void accountCreated(String userId) {
        this.createdUserId = userId;
    }

    /** True for the account this call created, and for no other id. */
    public boolean createdInThisCall(String userId) {
        return createdUserId != null && createdUserId.equals(userId);
    }
}
