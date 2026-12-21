package vacademy.io.admin_core_service.features.telephony.core;

import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.live_session.provider.entity.AppConfig;
import vacademy.io.admin_core_service.features.live_session.provider.repository.AppConfigRepository;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Mails the team when a calling provider account runs low, and at once when calls start being
 * refused for lack of balance.
 *
 * <p>Kashi, 2026-12-21: the Plivo master account ran dry at 19:01 IST and again at 20:02; 6,172 AI
 * calls were refused before anyone noticed. Nothing told us the balance was falling.
 *
 * <p>Settings live in {@code app_config}, so they change without a deploy:
 * <ul>
 *   <li>{@value #KEY_EMAILS}: comma-separated recipients. Empty = no mail (the check still logs).</li>
 *   <li>{@value #KEY_USD}: alert when a USD account (Plivo) is below this. Default {@value #DEFAULT_USD}.</li>
 *   <li>{@value #KEY_INR}: alert when an INR account (Exotel) is below this. Default {@value #DEFAULT_INR}.</li>
 *   <li>{@value #KEY_INSTITUTE}: the institute the mail is sent from (its mail settings). Required.</li>
 * </ul>
 * The time of each mail is kept in {@code app_config} too, so four replicas send one mail, not four,
 * and a balance that stays low is reported again every {@link #REPEAT}, not every check.
 */
@Slf4j
@Service
public class TelephonyBalanceAlertService {

    static final String KEY_EMAILS = "telephony_balance_alert_emails";
    static final String KEY_USD = "telephony_balance_alert_usd";
    static final String KEY_INR = "telephony_balance_alert_inr";
    /**
     * The institute whose mail settings send the alert: the notification service refuses a send with
     * no institute ("instituteId is required", first live test 2026-12-21).
     */
    static final String KEY_INSTITUTE = "telephony_balance_alert_institute";
    static final int DEFAULT_USD = 100;
    static final int DEFAULT_INR = 2000;
    /** Prefix of the keys that remember when each alert last went out (app_config keys are ≤ 50 chars). */
    static final String SENT_PREFIX = "tel_bal_sent:";
    static final Duration REPEAT = Duration.ofHours(3);
    static final Duration REFUSED_REPEAT = Duration.ofMinutes(30);
    private static final DateTimeFormatter IST =
            DateTimeFormatter.ofPattern("d MMM, h:mm a").withZone(ZoneId.of("Asia/Kolkata"));

    @Autowired private AppConfigRepository config;
    @Autowired @Lazy private TelephonyBalanceService balances;
    @Autowired @Lazy private NotificationService notifications;

    /** Every 10 minutes on one replica: compare each readable balance with its threshold. */
    @Scheduled(cron = "0 4/10 * * * ?")
    @SchedulerLock(name = "TelephonyBalanceAlert", lockAtMostFor = "PT8M", lockAtLeastFor = "PT1M")
    public void check() {
        try {
            checkRows(balances.balances(true));
        } catch (Exception e) {
            log.warn("telephony balance alert: check failed ({})", e.getClass().getSimpleName());
        }
    }

    void checkRows(List<Map<String, Object>> rows) {
        for (Map<String, Object> r : rows) {
            if (!"ok".equals(r.get("status")) || !(r.get("balance") instanceof Number n)) continue;
            String currency = String.valueOf(r.get("currency"));
            Integer threshold = threshold(currency);
            double balance = n.doubleValue();
            if (threshold == null || balance >= threshold) continue;
            String who = r.get("institute_name") != null ? r.get("institute_name") + ", " : "";
            String account = r.get("vendor") + " (" + who + r.get("account") + ")";
            String amount = currency + " " + String.format("%.2f", balance);
            log.warn("telephony balance alert: {} is at {}, below {}", account, amount, threshold);
            if (!due("low:" + r.get("vendor") + ":" + r.get("institute_id"), REPEAT)) continue;
            send("Calling balance low: " + account + " has " + amount,
                    "<p><strong>" + esc(account) + "</strong> has <strong>" + esc(amount) + "</strong> left, "
                            + "below the alert level of " + esc(currency) + " " + threshold + ".</p>"
                            + "<p>When it reaches zero the provider refuses every call. AI calls wait in the "
                            + "queue until it is topped up, and human calls fail.</p>"
                            + (r.get("message") != null ? "<p>" + esc(String.valueOf(r.get("message"))) + "</p>" : "")
                            + footer());
        }
    }

    /**
     * A call was just refused because the provider account has no money. Called by the AI call
     * queue on every such refusal; mails at most once per {@link #REFUSED_REPEAT}. Never throws.
     */
    public void providerRefusedForBalance(String instituteId, String providerMessage) {
        try {
            if (!due("refused", REFUSED_REPEAT)) return;
            send("AI calls are failing: calling provider is out of balance",
                    "<p>The calling provider is refusing AI calls with <em>Insufficient balance</em> "
                            + "(first seen for institute " + esc(instituteId) + " at "
                            + esc(IST.format(Instant.now())) + " IST).</p>"
                            + "<p>Waiting calls are held in the queue and are not lost. They start again "
                            + "within 5 minutes of a top-up.</p>" + footer());
        } catch (Exception e) {
            log.warn("telephony balance alert: refusal mail failed ({})", e.getClass().getSimpleName());
        }
    }

    Integer threshold(String currency) {
        if ("USD".equalsIgnoreCase(currency)) return config.getIntConfig(KEY_USD, DEFAULT_USD);
        if ("INR".equalsIgnoreCase(currency)) return config.getIntConfig(KEY_INR, DEFAULT_INR);
        return null;
    }

    /** True, and remembered, if this alert has not gone out within {@code repeat}. */
    boolean due(String what, Duration repeat) {
        String key = SENT_PREFIX + what;
        if (key.length() > 50) key = SENT_PREFIX + Integer.toHexString(what.hashCode());
        long now = Instant.now().toEpochMilli();
        Optional<AppConfig> last = config.findByConfigKey(key);
        if (last.isPresent()) {
            try {
                if (now - Long.parseLong(last.get().getConfigValue()) < repeat.toMillis()) return false;
            } catch (NumberFormatException ignored) {
                // A hand-edited value: treat as never sent.
            }
        }
        config.save(AppConfig.builder().configKey(key).configValue(Long.toString(now))
                .description("When this telephony balance alert last went out (epoch ms)")
                .updatedAt(new Date()).build());
        return true;
    }

    List<String> recipients() {
        String raw = config.findByConfigKey(KEY_EMAILS).map(AppConfig::getConfigValue).orElse("");
        List<String> out = new ArrayList<>();
        Arrays.stream(raw.split("[,;\\s]+")).map(String::trim).filter(s -> s.contains("@")).forEach(out::add);
        return out;
    }

    private void send(String subject, String html) {
        List<String> to = recipients();
        String from = config.findByConfigKey(KEY_INSTITUTE).map(AppConfig::getConfigValue)
                .map(String::trim).orElse("");
        if (to.isEmpty() || from.isEmpty()) {
            log.warn("telephony balance alert: {} or {} not set — not mailed: {}", KEY_EMAILS, KEY_INSTITUTE, subject);
            return;
        }
        for (String email : to) {
            try {
                notifications.sendUnified(UnifiedSendRequest.builder()
                        .instituteId(from)
                        .channel("EMAIL")
                        .recipients(List.of(UnifiedSendRequest.Recipient.builder().email(email).build()))
                        .options(UnifiedSendRequest.SendOptions.builder()
                                .emailSubject(subject)
                                .emailBody(html)
                                .emailType("UTILITY_EMAIL")
                                .source("telephony-balance-alert")
                                .build())
                        .build());
            } catch (Exception e) {
                log.warn("telephony balance alert: mail to one recipient failed ({})", e.getClass().getSimpleName());
            }
        }
    }

    private static String footer() {
        return "<p style=\"color:#666\">Automatic alert. Thresholds and recipients are in app_config ("
                + KEY_EMAILS + ", " + KEY_USD + ", " + KEY_INR + ").</p>";
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
