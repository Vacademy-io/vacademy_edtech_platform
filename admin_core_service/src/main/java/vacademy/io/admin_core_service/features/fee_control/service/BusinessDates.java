package vacademy.io.admin_core_service.features.fee_control.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Date;

/**
 * The calendar day a fee payment counts on. One rule, the one the collection reports use
 * ({@code PaymentLogRepository.PAID_AT}), in the institute's time zone: the payment date when
 * it differs from the day the row was written and lies between ten years before and one day
 * after it; otherwise the moment the row was written.
 */
public final class BusinessDates {

    private BusinessDates() {
    }

    /**
     * The same rule as SQL, yielding a date. Reads {@code pl} (payment_log) and the named
     * parameter {@code :timeZone}, an IANA zone the caller has validated.
     */
    public static final String SQL = """
            CAST((CASE WHEN pl.date IS NOT NULL AND pl.date <> CAST(pl.created_at AS date)
                            AND pl.date >= CAST(pl.created_at AS date) - 3650
                            AND pl.date <= CAST(pl.created_at AS date) + 1
                       THEN CAST(pl.date AS timestamp) + INTERVAL '12 hours'
                       ELSE pl.created_at END) AT TIME ZONE 'UTC' AT TIME ZONE :timeZone AS date)""";

    /**
     * @param paymentDate the date stored on the payment, may be null
     * @param createdAt   when the row was (or is being) written, as stored: a UTC wall-clock time
     */
    public static LocalDate of(LocalDate paymentDate, LocalDateTime createdAt, ZoneId zone) {
        LocalDate writtenOn = createdAt.toLocalDate();
        if (paymentDate != null && !paymentDate.equals(writtenOn)
                && !paymentDate.isBefore(writtenOn.minusDays(3650))
                && !paymentDate.isAfter(writtenOn.plusDays(1))) {
            return inZone(paymentDate.atTime(12, 0), zone);
        }
        return inZone(createdAt, zone);
    }

    private static LocalDate inZone(LocalDateTime utc, ZoneId zone) {
        return utc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDate();
    }

    /** The day a {@code Date} holds, as it is stored in a DATE column by this service. */
    public static LocalDate dayOf(Date date) {
        if (date == null) {
            return null;
        }
        if (date instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        return Instant.ofEpochMilli(date.getTime()).atZone(ZoneId.systemDefault()).toLocalDate();
    }

    /** The first stored instant (UTC wall clock) a row written on {@code day} in {@code zone} can carry. */
    public static LocalDateTime startOfDayUtc(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
