package vacademy.io.admin_core_service.features.product_config.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.product_config.dto.SignupEventDTO;

import java.util.List;
import java.util.UUID;

/**
 * Sign-ups that were started and not finished, so the team can reach the person.
 *
 * <p>The first sign-up screen asks for the name, phone and institute with the email; auth-service
 * reports them here when it sends the email code ({@link #started}). When the sign-up goes
 * through, the row is closed ({@link #completed}). A start still open after
 * {@link #ALERT_AFTER_MINUTES} minutes is reported to the product's alert recipients once, by
 * the same mail and WhatsApp alert a finished sign-up sends, marked "did not finish".
 *
 * <p>Not a CRM lead on purpose: a lead gets a user record for its email, and sign-up refuses an
 * email that already has one, so the person could never finish.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductSignupStartService {

    /** Long enough to enter a code, fill the form and pay; short enough to call back the same hour. */
    static final int ALERT_AFTER_MINUTES = 30;
    /** A start older than this is no longer worth an alert (a backlog after downtime). */
    static final int ALERT_WITHIN_HOURS = 24;
    static final int MAX_PER_RUN = 20;
    public static final String ABANDONED_METHOD = "Started, did not finish";

    private final JdbcTemplate jdbc;
    private final ProductAlertService alerts;

    /** The first screen was submitted. Typing the details again updates the same row. */
    public void started(String productKey, SignupEventDTO event) {
        if (event == null || !StringUtils.hasText(event.getEmail()) || !StringUtils.hasText(productKey)) return;
        try {
            jdbc.update("INSERT INTO product_signup_start (id, product_key, email, full_name, phone, institute_name, "
                            + "country, plan, source, utm_source, utm_medium, utm_campaign, utm_content, utm_term) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                            + "ON CONFLICT (product_key, lower(email)) DO UPDATE SET "
                            + "full_name = COALESCE(EXCLUDED.full_name, product_signup_start.full_name), "
                            + "phone = COALESCE(EXCLUDED.phone, product_signup_start.phone), "
                            + "institute_name = COALESCE(EXCLUDED.institute_name, product_signup_start.institute_name), "
                            + "country = COALESCE(EXCLUDED.country, product_signup_start.country), "
                            + "plan = COALESCE(EXCLUDED.plan, product_signup_start.plan), "
                            + "source = COALESCE(EXCLUDED.source, product_signup_start.source), "
                            + "utm_source = COALESCE(EXCLUDED.utm_source, product_signup_start.utm_source), "
                            + "utm_medium = COALESCE(EXCLUDED.utm_medium, product_signup_start.utm_medium), "
                            + "utm_campaign = COALESCE(EXCLUDED.utm_campaign, product_signup_start.utm_campaign), "
                            + "utm_content = COALESCE(EXCLUDED.utm_content, product_signup_start.utm_content), "
                            + "utm_term = COALESCE(EXCLUDED.utm_term, product_signup_start.utm_term), "
                            + "updated_at = now()",
                    UUID.randomUUID().toString(), productKey.trim().toLowerCase(), event.getEmail().trim(),
                    clip(event.getFullName(), 255), clip(event.getPhone(), 32), clip(event.getInstituteName(), 255),
                    clip(event.getCountry(), 80), clip(event.getPlan(), 64), clip(event.getSource(), 191),
                    clip(event.getUtmSource(), 191), clip(event.getUtmMedium(), 191), clip(event.getUtmCampaign(), 191),
                    clip(event.getUtmContent(), 191), clip(event.getUtmTerm(), 191));
        } catch (Exception e) {
            log.warn("[signup-start] {}: start of {} not recorded: {}", productKey, event.getEmail(), e.getMessage());
        }
    }

    /** The sign-up went through: nothing to chase. */
    public void completed(String productKey, String email) {
        if (!StringUtils.hasText(email) || !StringUtils.hasText(productKey)) return;
        try {
            jdbc.update("UPDATE product_signup_start SET completed_at = now(), updated_at = now() "
                    + "WHERE product_key = ? AND lower(email) = lower(?) AND completed_at IS NULL",
                    productKey.trim().toLowerCase(), email.trim());
        } catch (Exception e) {
            log.warn("[signup-start] {}: completion of {} not recorded: {}", productKey, email, e.getMessage());
        }
    }

    @Scheduled(cron = "${product.signup-start.alert-cron:40 */5 * * * *}")
    @SchedulerLock(name = "ProductSignupStartAlertJob", lockAtMostFor = "PT4M", lockAtLeastFor = "PT30S")
    public void alertAbandoned() {
        try {
            for (SignupEventDTO event : claimAbandoned()) {
                alerts.signupAbandoned(event.getInstituteId(), event);
            }
        } catch (Exception e) {
            log.warn("[signup-start] abandoned sign-up alerts failed: {}", e.getMessage());
        }
    }

    /**
     * Starts to alert about, each claimed exactly once (alerted_at is set in the same statement, so
     * another replica never takes the same row). A start whose email meanwhile owns a workspace of
     * the product (it finished with Google, or before this table existed) is closed, not alerted.
     * The product key travels in {@code instituteId}: an unfinished sign-up has no institute.
     */
    List<SignupEventDTO> claimAbandoned() {
        jdbc.update("UPDATE product_signup_start s SET completed_at = now(), updated_at = now() "
                + "WHERE s.completed_at IS NULL AND s.alerted_at IS NULL AND EXISTS (SELECT 1 FROM institutes i "
                + "WHERE i.product = s.product_key AND lower(i.email) = lower(s.email))");
        return jdbc.query("UPDATE product_signup_start SET alerted_at = now(), updated_at = now() WHERE id IN ("
                        + "SELECT id FROM product_signup_start WHERE completed_at IS NULL AND alerted_at IS NULL "
                        + "AND started_at < now() - make_interval(mins => ?) "
                        + "AND started_at > now() - make_interval(hours => ?) "
                        + "ORDER BY started_at LIMIT ? FOR UPDATE SKIP LOCKED) "
                        + "RETURNING product_key, email, full_name, phone, institute_name, country, plan, source, "
                        + "utm_source, utm_medium, utm_campaign, utm_content, utm_term",
                (rs, n) -> SignupEventDTO.builder()
                        .instituteId(rs.getString("product_key"))
                        .email(rs.getString("email"))
                        .fullName(rs.getString("full_name"))
                        .phone(rs.getString("phone"))
                        .instituteName(rs.getString("institute_name"))
                        .country(rs.getString("country"))
                        .plan(rs.getString("plan"))
                        .source(rs.getString("source"))
                        .utmSource(rs.getString("utm_source"))
                        .utmMedium(rs.getString("utm_medium"))
                        .utmCampaign(rs.getString("utm_campaign"))
                        .utmContent(rs.getString("utm_content"))
                        .utmTerm(rs.getString("utm_term"))
                        .method(ABANDONED_METHOD)
                        .build(),
                ALERT_AFTER_MINUTES, ALERT_WITHIN_HOURS, MAX_PER_RUN);
    }

    private static String clip(String value, int max) {
        if (!StringUtils.hasText(value)) return null;
        String v = value.trim();
        return v.length() <= max ? v : v.substring(0, max);
    }
}
