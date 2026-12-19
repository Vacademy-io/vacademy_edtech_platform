package vacademy.io.admin_core_service.features.fee_control.service;

import org.springframework.http.HttpStatus;
import vacademy.io.common.exceptions.VacademyException;

/**
 * A fee control rule refusing a request: a 400 with the same sentence as before, plus a stable
 * {@link #getCode() code} a screen can act on without reading the wording. Still a
 * {@link VacademyException}, so everything that catches or reports one behaves as it did.
 */
public class FeeControlRefusal extends VacademyException {

    /** Dated on or before the period lock. */
    public static final String PERIOD_LOCKED = "PERIOD_LOCKED";
    /** On a day that is closed for the centre (or the institute itself), or closing a closed day. */
    public static final String DAY_CLOSED = "DAY_CLOSED";
    /** Dated further back than the institute allows. */
    public static final String BACKDATE_LIMIT = "BACKDATE_LIMIT";
    /** Dated after today where that is not allowed. */
    public static final String FUTURE_DATE = "FUTURE_DATE";
    /** A discount above what may be given without a request. */
    public static final String APPROVAL_REQUIRED = "APPROVAL_REQUIRED";
    /** Deciding a request the caller raised. */
    public static final String OWN_REQUEST = "OWN_REQUEST";
    /** The payment has a refund or a return on record. */
    public static final String REFUND_ON_RECORD = "REFUND_ON_RECORD";
    /** The institute has not turned this part of fee controls on. */
    public static final String NOT_ENABLED = "NOT_ENABLED";
    /** The request is not in the state this step needs (already decided, not approved yet, ...). */
    public static final String WRONG_STATUS = "WRONG_STATUS";
    /** More than the payment still has to give back, or not an amount. */
    public static final String AMOUNT_NOT_REFUNDABLE = "AMOUNT_NOT_REFUNDABLE";
    /** The payment is not one this can be done to (not paid, not recorded by hand, a shop payment). */
    public static final String PAYMENT_NOT_ELIGIBLE = "PAYMENT_NOT_ELIGIBLE";
    /** Something the request must carry is missing or cannot be read. */
    public static final String INVALID_REQUEST = "INVALID_REQUEST";
    /** The record named does not exist. */
    public static final String NOT_FOUND = "NOT_FOUND";

    private final String code;

    public FeeControlRefusal(String code, String message) {
        super(HttpStatus.BAD_REQUEST, message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
