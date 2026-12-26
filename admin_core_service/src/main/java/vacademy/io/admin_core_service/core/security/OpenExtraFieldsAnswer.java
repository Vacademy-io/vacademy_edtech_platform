package vacademy.io.admin_core_service.core.security;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * {@code open.extra-fields.answer} (env OPEN_EXTRA_FIELDS_ANSWER): whether a few answers that need
 * no sign-in carry the fields their pages do not read.
 *
 * <p>{@code full} (the default, and any other value) answers with every field. {@code minimal}
 * leaves these empty, each in the form it has for a record in which it was never filled:
 * <ul>
 *   <li>identity check status of a registration: {@code dob} and {@code pan_name} of the summary;</li>
 *   <li>public blog list and post: {@code author_user_id}, {@code created_by}, {@code updated_by};</li>
 *   <li>public leaderboard: {@code userId} of each row, and {@code currentUser};</li>
 *   <li>events of one call: every field except {@code status} and {@code durationSeconds};</li>
 *   <li>certificate verification answers: {@code learner_username}, {@code learner_first_name},
 *       {@code learner_last_name}, {@code learner_email};</li>
 *   <li>one payment by its id: every field except {@code id}, {@code payment_status}, {@code status},
 *       {@code payment_amount} and {@code currency}.</li>
 * </ul>
 *
 * <p>The value is read once, when the service starts.
 */
@Slf4j
@Component
public class OpenExtraFieldsAnswer {

    public static final String PROPERTY = "open.extra-fields.answer";

    @Value("${open.extra-fields.answer:full}")
    String answer = "full";

    @PostConstruct
    void logValue() {
        log.info("Fields of open answers that no page reads: {}={}.", PROPERTY, isMinimal() ? "minimal" : "full");
    }

    /** True only for the value {@code minimal}; every other value is read as {@code full}. */
    public boolean isMinimal() {
        return "minimal".equalsIgnoreCase(answer == null ? "" : answer.trim());
    }
}
