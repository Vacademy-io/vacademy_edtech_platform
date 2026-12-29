package vacademy.io.admin_core_service.features.counselor_pool.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.audience.service.LeadAssignmentNotifier;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.counselor_pool.entity.CounselorPool;
import vacademy.io.admin_core_service.features.counselor_pool.enums.PoolMessageField;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.notification.dto.WhatsappRequest;
import vacademy.io.admin_core_service.features.notification.util.PhoneCountryUtil;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * What happens around a change of counsellor besides the new-lead bell:
 * <ul>
 *   <li>the new counsellor gets the email / WhatsApp their pool has switched on;</li>
 *   <li>the counsellor who had the lead before is told, by bell, that it is no longer theirs.</li>
 * </ul>
 *
 * <p>{@code UserLeadProfileService} reports every change here, whatever made it (pool rotation,
 * form or CSV owner, admin edit, bulk assign, backup, AI call), so a new assignment path is
 * covered without doing anything. Nothing goes out before the change is committed, and it goes
 * out on another thread, so a slow or failing send can never hold up or undo an assignment.
 *
 * <p>Changes made together are told together: one message per counsellor for everything in one
 * transaction, or in one {@link Batch} (a CSV import commits row by row, on several threads).
 */
@Slf4j
@Service
public class CounsellorAssignmentMessenger {

    /** Rows listed in the email about several leads; the rest are only counted. */
    static final int MAX_LISTED = 50;
    /** WhatsApp rejects an empty placeholder. */
    private static final String BLANK = "-";
    private static final String SEE_CRM = "see the CRM";

    /**
     * One lead whose counsellor changed.
     *
     * @param previousId      who had it, null for a first assignment
     * @param counsellorId    who has it now, null when it was unassigned
     * @param bellAfterCommit the caller raises the new counsellor's alert after the commit (admin
     *                        changes) rather than right after the assignment (pool, form, AI call).
     *                        The previous counsellor's alert is about the same lead, so it has to be
     *                        cleared before the new one is raised, or both would go.
     * @param lead            the keys of the lead-assigned workflow event (leadName, leadMobile,
     *                        campaignName, poolId, counselorEmail ...)
     */
    public record Change(String instituteId, String leadUserId, String previousId, String counsellorId,
                         String counsellorName, boolean bellAfterCommit, Map<String, Object> lead) {

        String text(String key) {
            Object v = lead == null ? null : lead.get(key);
            return v == null || v.toString().isBlank() ? null : v.toString().trim();
        }
    }

    /** Collects changes of several transactions (and threads); see {@link #openBatch()}. */
    public static final class Batch {
        private final List<Change> changes = new ArrayList<>();

        private synchronized void add(List<Change> more) {
            changes.addAll(more);
        }

        private synchronized List<Change> drain() {
            List<Change> out = List.copyOf(changes);
            changes.clear();
            return out;
        }
    }

    private static final ThreadLocal<Batch> CURRENT = new ThreadLocal<>();

    private final CounselorPoolRepository poolRepository;
    private final InstituteRepository instituteRepository;
    private final NotificationService notificationService;
    private final LeadAssignmentNotifier bell;
    private final AuthService authService;
    private final Executor executor;

    public CounsellorAssignmentMessenger(CounselorPoolRepository poolRepository,
                                         InstituteRepository instituteRepository,
                                         NotificationService notificationService,
                                         LeadAssignmentNotifier bell,
                                         AuthService authService,
                                         @Qualifier("taskExecutor") Executor executor) {
        this.poolRepository = poolRepository;
        this.instituteRepository = instituteRepository;
        this.notificationService = notificationService;
        this.bell = bell;
        this.authService = authService;
        this.executor = executor;
    }

    // ── Collecting ──────────────────────────────────────────────────────────

    /** Start grouping; run the work through {@link #within} and finish with {@link #send}. */
    public Batch openBatch() {
        return new Batch();
    }

    /** Runs {@code work} with its changes held in {@code batch} instead of going out on commit. */
    public <T> T within(Batch batch, Supplier<T> work) {
        Batch before = CURRENT.get();
        CURRENT.set(batch);
        try {
            return work.get();
        } finally {
            if (before == null) CURRENT.remove();
            else CURRENT.set(before);
        }
    }

    public void send(Batch batch) {
        // Each transaction of a batch cleared its own old alerts, unless it held several changes.
        dispatch(batch.drain(), true);
    }

    /** Report a change. Ignored when the counsellor is the same as before. */
    public void changed(Change change) {
        if (Objects.equals(blankToNull(change.previousId()), blankToNull(change.counsellorId()))) return;
        if (!change.bellAfterCommit()) clearOldAlert(change);
        Batch batch = CURRENT.get();
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            committed(List.of(change), batch);
            return;
        }
        // Looked up in the transaction's own list, so a REQUIRES_NEW inside another transaction
        // follows its own commit or rollback.
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            if (s instanceof AfterCommit open && open.owner() == this && !open.done) {
                open.changes.add(change);
                return;
            }
        }
        AfterCommit fresh = new AfterCommit(batch);
        fresh.changes.add(change);
        TransactionSynchronizationManager.registerSynchronization(fresh);
    }

    private final class AfterCommit implements TransactionSynchronization {
        private final List<Change> changes = new ArrayList<>();
        private final Batch batch;
        private boolean done;

        private AfterCommit(Batch batch) {
            this.batch = batch;
        }

        private CounsellorAssignmentMessenger owner() {
            return CounsellorAssignmentMessenger.this;
        }

        @Override
        public void afterCommit() {
            done = true;
            committed(changes, batch);
        }
    }

    private void committed(List<Change> changes, Batch batch) {
        // A single admin edit raises the new counsellor's sticky alert right after this returns,
        // under the same lead, so the old one must be gone first: done here, not on the executor.
        if (changes.size() == 1 && changes.get(0).bellAfterCommit()) clearOldAlert(changes.get(0));
        if (batch != null) batch.add(changes);
        else dispatch(changes, changes.size() > 1);
    }

    private void clearOldAlert(Change c) {
        if (blankToNull(c.previousId()) == null) return;
        try {
            notificationService.deactivateSystemAlertsForEntity(
                    c.instituteId(), LeadAssignmentNotifier.LEAD_ENTITY, c.leadUserId());
        } catch (Exception e) {
            log.warn("Could not clear the old alert of lead {}: {}", c.leadUserId(), e.getMessage());
        }
    }

    // ── Sending ─────────────────────────────────────────────────────────────

    private void dispatch(List<Change> changes, boolean clearOldAlerts) {
        if (changes.isEmpty()) return;
        List<Change> copy = List.copyOf(changes);
        try {
            executor.execute(() -> deliver(copy, clearOldAlerts));
        } catch (Exception e) {
            log.warn("Counsellor messages for {} lead(s) not sent: {}", copy.size(), e.getMessage());
        }
    }

    private void deliver(List<Change> changes, boolean clearOldAlerts) {
        if (clearOldAlerts) {
            changes.stream().filter(Change::bellAfterCommit).forEach(this::clearOldAlert);
        }

        Map<List<String>, List<Change>> byPrevious = new LinkedHashMap<>();
        Map<List<String>, List<Change>> byPoolAndNew = new LinkedHashMap<>();
        for (Change c : changes) {
            if (blankToNull(c.previousId()) != null) {
                byPrevious.computeIfAbsent(List.of(c.instituteId(), c.previousId()), k -> new ArrayList<>()).add(c);
            }
            if (blankToNull(c.counsellorId()) != null && c.text("poolId") != null) {
                byPoolAndNew.computeIfAbsent(List.of(c.text("poolId"), c.counsellorId()), k -> new ArrayList<>()).add(c);
            }
        }
        byPrevious.forEach((k, list) -> {
            try {
                tellPrevious(k.get(0), k.get(1), list);
            } catch (Exception e) {
                log.warn("Could not tell counsellor {} about {} moved lead(s): {}", k.get(1), list.size(), e.getMessage());
            }
        });
        byPoolAndNew.forEach((k, list) -> {
            try {
                tellNew(k.get(0), list);
            } catch (Exception e) {
                log.warn("Pool {} messages to counsellor {} failed: {}", k.get(0), k.get(1), e.getMessage());
            }
        });
    }

    private void tellPrevious(String instituteId, String previousId, List<Change> list) {
        Change first = list.get(0);
        String leadName = list.size() == 1 ? leadName(first) : null;
        boolean oneOwner = list.stream().map(c -> String.valueOf(c.counsellorId())).distinct().count() == 1;
        bell.notifyMovedAway(instituteId, previousId, list.size(), leadName,
                oneOwner ? first.counsellorName() : null,
                list.stream().allMatch(c -> blankToNull(c.counsellorId()) == null));
    }

    private String leadName(Change c) {
        if (c.text("leadName") != null) return c.text("leadName");
        try {
            List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(List.of(c.leadUserId()));
            return users == null || users.isEmpty() ? null : users.get(0).getFullName();
        } catch (Exception e) {
            return null;
        }
    }

    private void tellNew(String poolId, List<Change> list) {
        CounselorPool pool = poolRepository.findById(poolId).orElse(null);
        Change first = list.get(0);
        if (pool == null || !Objects.equals(pool.getInstituteId(), first.instituteId())) return;

        if (Boolean.TRUE.equals(pool.getNotifyEmail()) && first.text("counselorEmail") != null) {
            try {
                notificationService.sendHtmlEmailViaUnified(first.text("counselorEmail"), emailSubject(list),
                        emailBody(pool, list), pool.getInstituteId(), null, null, "UTILITY_EMAIL", "LEAD_ASSIGNED");
            } catch (Exception e) {
                log.warn("Lead email to counsellor {} failed: {}", first.counsellorId(), e.getMessage());
            }
        }
        if (Boolean.TRUE.equals(pool.getNotifyWhatsapp()) && blankToNull(pool.getWhatsappTemplateName()) != null) {
            try {
                sendWhatsapp(pool, list);
            } catch (Exception e) {
                log.warn("Lead WhatsApp to counsellor {} failed: {}", first.counsellorId(), e.getMessage());
            }
        }
    }

    private void sendWhatsapp(CounselorPool pool, List<Change> list) {
        Change first = list.get(0);
        boolean india = PhoneCountryUtil.defaultsToIndia(instituteRepository.findById(pool.getInstituteId())
                .map(i -> i.getCountry()).orElse(null));
        String phone = PhoneCountryUtil.normalizePhone(first.text("counselorMobile"), india);
        if (blankToNull(phone) == null) {
            log.info("Counsellor {} has no mobile number; lead WhatsApp skipped", first.counsellorId());
            return;
        }
        Map<String, String> values = new HashMap<>();
        PoolNotificationSettings.variables(pool).forEach((placeholder, key) ->
                PoolMessageField.fromKey(key).ifPresent(f -> values.put(placeholder, value(f, pool, list))));
        WhatsappRequest request = new WhatsappRequest();
        request.setTemplateName(pool.getWhatsappTemplateName());
        request.setLanguageCode(blankToNull(pool.getWhatsappTemplateLanguage()));
        request.setUserDetails(List.of(Map.of(phone, values)));
        request.setWhatsappSender(blankToNull(pool.getWhatsappSender()));
        notificationService.sendWhatsappViaUnified(request, pool.getInstituteId());
    }

    /** A template has room for one lead, so several leads read "12 leads ... see the CRM". */
    static String value(PoolMessageField field, CounselorPool pool, List<Change> list) {
        Change first = list.get(0);
        boolean many = list.size() > 1;
        String v = switch (field) {
            case COUNSELLOR_NAME -> first.text("counselorName") != null
                    ? first.text("counselorName") : first.counsellorName();
            case LEAD_NAME -> many ? list.size() + " leads" : first.text("leadName");
            case LEAD_PHONE -> many ? SEE_CRM : first.text("leadMobile");
            case LEAD_EMAIL -> many ? SEE_CRM : first.text("leadEmail");
            case CAMPAIGN_NAME -> list.stream().map(c -> String.valueOf(c.text("campaignName"))).distinct().count() > 1
                    ? "several lists" : first.text("campaignName");
            case POOL_NAME -> pool.getName();
        };
        // WhatsApp also refuses line breaks, tabs and long runs of spaces inside a value.
        return v == null || v.isBlank() ? BLANK : v.trim().replaceAll("\\s+", " ");
    }

    static String emailSubject(List<Change> list) {
        if (list.size() > 1) return list.size() + " new leads assigned to you";
        String name = list.get(0).text("leadName");
        return name == null ? "New lead assigned to you"
                : "New lead assigned to you: " + name.replaceAll("\\s+", " ");
    }

    static String emailBody(CounselorPool pool, List<Change> list) {
        String who = value(PoolMessageField.COUNSELLOR_NAME, pool, list);
        StringBuilder b = new StringBuilder("<p>Hello").append(BLANK.equals(who) ? "" : " " + esc(who)).append(",</p><p>")
                .append(list.size() > 1 ? list.size() + " leads have" : "A new lead has")
                .append(" been assigned to you.</p>")
                .append("<table cellpadding=\"6\" style=\"border-collapse:collapse\"><tr>");
        for (String h : List.of("Name", "Phone", "Email", "List")) {
            b.append("<th align=\"left\" style=\"border-bottom:1px solid #ccc\">").append(h).append("</th>");
        }
        b.append("</tr>");
        for (Change c : list.subList(0, Math.min(MAX_LISTED, list.size()))) {
            b.append("<tr>");
            for (String key : List.of("leadName", "leadMobile", "leadEmail", "campaignName")) {
                b.append("<td>").append(c.text(key) == null ? BLANK : esc(c.text(key))).append("</td>");
            }
            b.append("</tr>");
        }
        b.append("</table>");
        if (list.size() > MAX_LISTED) {
            b.append("<p>and ").append(list.size() - MAX_LISTED).append(" more in the CRM.</p>");
        }
        return b.toString();
    }

    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
