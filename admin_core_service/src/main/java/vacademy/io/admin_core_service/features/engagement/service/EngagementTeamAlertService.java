package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.spi.Subject;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The engine needs a human: a reply it won't answer on its own, or a request for an asset it
 * doesn't hold. The inbox task is the durable record; this tells people straight away, by a bell
 * alert AND an email. Recipients are the team members chosen on the engine plus the lead's own
 * counsellor; only when both are missing does it fall back to whoever created the engine.
 * Each channel is best-effort and independent: a failed email never hides the alert, and neither
 * can break the reply flow.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementTeamAlertService {

    private static final String ACTOR = "ENGAGEMENT_ENGINE";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final NotificationService notificationService;
    private final AuthService authService;
    private final EngagementCoordinationDao coordinationDao;
    private final ContactResolver contactResolver;

    /** For the engines that hand leads to a list (a counsellor-less lead's message); optional. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository engineRepository;

    /** A person asked for material the engine's assets don't hold. */
    public void notifyMissing(EngagementEngine engine, EngagementMember member, EngagementAction task,
                              String requestedMaterial, String theirMessage) {
        String wanted = requestedMaterial != null && !requestedMaterial.isBlank() ? requestedMaterial : "some material";
        String who = personLabel(member);
        notifyHumanNeeded(engine, member, task, who + " asked for " + wanted,
                "asked for \"" + wanted + "\" and the engine \"" + engine.getName()
                        + "\" has nothing like it in its assets. Their message: " + theirMessage
                        + "\n\nSend it from the Engagement inbox (a holding reply is already drafted), "
                        + "and add it to the engine's assets so the agent can share it next time.");
    }

    /** Any reply the engine hands to a person: why, and what they said. */
    public void notifyEscalated(EngagementEngine engine, EngagementMember member, EngagementAction task,
                                String reason, String theirMessage) {
        notifyHumanNeeded(engine, member, task, personLabel(member) + " is waiting for your reply",
                "wrote to the engine \"" + engine.getName() + "\" and it needs a person: " + reason
                        + (theirMessage != null && !theirMessage.isBlank() ? "\nTheir message: " + theirMessage : "")
                        + "\n\nOpen the Engagement inbox to answer.");
    }

    /**
     * @param headline the alert title
     * @param detail   the sentence after the person's name and number
     */
    public void notifyHumanNeeded(EngagementEngine engine, EngagementMember member, EngagementAction task,
                                  String headline, String detail) {
        try {
            List<String> recipients = recipients(engine, member);
            if (recipients.isEmpty()) {
                log.info("Engine {} needs a human but has nobody to tell; the inbox task remains", engine.getId());
                return;
            }
            Subject who = contactResolver.resolve(List.of(member)).get(0);
            String body = withContact(who) + " " + detail;
            sendAlert(engine, recipients, headline, body, "ENGAGEMENT_ACTION", task.getId());
            sendEmail(engine, recipients, headline, body);
        } catch (Exception e) {
            log.warn("Team alert failed for engine {}: {}", engine.getId(), e.getMessage());
        }
    }

    /**
     * O5: an interested lead was handed to a counsellor. The counsellor is told the lead is theirs, with the
     * time to contact them in; the engine's other contacts are told who it went to. When nobody could be
     * assigned, everyone told hears that, so an interested lead is never left without a person.
     *
     * @param what           "Interested lead" or "Demo agreed"
     * @param counsellorId   the counsellor the lead went to, or null when nobody could be assigned
     * @param contactMinutes the engine's contact-within limit
     * @param detail         the sentence after the person's name and number
     * @return the people emailed (names, else addresses), for the lead's journey
     */
    public List<String> notifyInterestedLead(EngagementEngine engine, EngagementMember member, String sourceKind,
                                             String sourceId, String what, String counsellorId,
                                             String counsellorName, int contactMinutes, String detail) {
        List<String> emailed = new java.util.ArrayList<>();
        try {
            List<String> recipients = recipients(engine, member);
            Subject who = contactResolver.resolve(List.of(member)).get(0);
            String lead = personLabel(who);
            String body = withContact(who) + " " + detail;
            boolean assigned = counsellorId != null && !counsellorId.isBlank();
            List<String> counsellor = assigned ? withAccess(engine.getInstituteId(), List.of(counsellorId)) : List.of();
            List<String> others = new java.util.ArrayList<>(recipients);
            others.removeAll(counsellor);
            if (!counsellor.isEmpty()) {
                String title = what + " assigned to you: " + lead;
                String text = body + "\n\nThis lead is yours now. Please contact them within " + duration(contactMinutes)
                        + ". The engine has stopped writing to them.";
                sendAlert(engine, counsellor, title, text, sourceKind, sourceId);
                emailed.addAll(sendEmail(engine.getInstituteId(), counsellor, title, text));
            }
            if (!others.isEmpty()) {
                String title = assigned
                        ? what + ": " + lead + ", assigned to " + (counsellorName != null && !counsellorName.isBlank()
                                ? counsellorName : "a counsellor")
                        : what + " NOT assigned: " + lead;
                String text = assigned ? body
                        : body + "\n\nNobody could be assigned: none of the engine's counsellors can take it now. "
                                + "Open the lead and assign a counsellor.";
                sendAlert(engine, others, title, text, sourceKind, sourceId);
                emailed.addAll(sendEmail(engine.getInstituteId(), others, title, text));
            }
        } catch (Exception e) {
            log.warn("Interested-lead alert failed for engine {}: {}", engine.getId(), e.getMessage());
        }
        return emailed;
    }

    /** "30 minutes", "2 hours", "1 day" for a contact-within limit. */
    static String duration(int minutes) {
        if (minutes >= 24 * 60 && minutes % (24 * 60) == 0) {
            int d = minutes / (24 * 60);
            return d + (d == 1 ? " day" : " days");
        }
        if (minutes >= 60 && minutes % 60 == 0) {
            int h = minutes / 60;
            return h + (h == 1 ? " hour" : " hours");
        }
        return minutes + " minutes";
    }

    /**
     * The engine's chosen contacts, then the lead's counsellor; the creator only if there is neither.
     * S8: only people who still hold an active role at the institute. Someone who left must not get
     * lead contact details, and when every chosen contact left the creator is asked instead.
     */
    List<String> recipients(EngagementEngine engine, EngagementMember member) {
        Set<String> ids = new LinkedHashSet<>(notifyUserIds(engine));
        String owner = member.getAudienceResponseId() != null
                ? coordinationDao.leadOwnerUserId(engine.getInstituteId(), member.getAudienceResponseId()) : null;
        if (owner != null) ids.add(owner);
        ids.removeIf(i -> i == null || i.isBlank());
        List<String> current = withAccess(engine.getInstituteId(), ids);
        if (current.isEmpty() && engine.getCreatedBy() != null && !engine.getCreatedBy().isBlank()) {
            current = withAccess(engine.getInstituteId(), List.of(engine.getCreatedBy()));
        }
        return current;
    }

    private List<String> notifyUserIds(EngagementEngine engine) {
        try {
            List<String> ids = JSON.readValue(engine.getNotifyUserIds() == null ? "[]" : engine.getNotifyUserIds(),
                    new TypeReference<List<String>>() {});
            return ids != null ? ids : List.of();
        } catch (Exception e) {
            log.warn("Engine {} has unreadable notify_user_ids: {}", engine.getId(), e.getMessage());
            return List.of();
        }
    }

    /**
     * Of these users, those with an active role at the institute, in order. When auth_service cannot
     * answer, everyone is kept: an outage must not silence every alert.
     */
    List<String> withAccess(String instituteId, java.util.Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) return List.of();
        List<String> wanted = List.copyOf(new LinkedHashSet<>(userIds));
        java.util.Map<String, List<String>> roles = authService.getActiveInstituteRolesOrNull(instituteId, wanted);
        if (roles == null) return wanted;
        List<String> out = new java.util.ArrayList<>();
        for (String id : wanted) {
            List<String> r = roles.get(id);
            if (r != null && !r.isEmpty()) out.add(id);
        }
        if (out.size() < wanted.size()) {
            log.info("Institute {}: {} alert recipient(s) without an active role skipped", instituteId,
                    wanted.size() - out.size());
        }
        return out;
    }

    /**
     * O4: a lead already handed to a counsellor wrote again (no engine answers them now). Their
     * counsellor is told, by bell and email; without one, the people the engines handing to that list
     * alert.
     *
     * @param leadRowId    the lead row in the interested-leads list
     * @param listId       that list
     * @param counsellorId the lead's counsellor, or null
     * @param contact      the phone or email they wrote from
     */
    public void notifyCounsellorOfMessage(String instituteId, String leadRowId, String listId, String counsellorId,
                                          String leadName, String contact, String channel, String text) {
        try {
            Set<String> ids = new LinkedHashSet<>();
            if (counsellorId != null && !counsellorId.isBlank()) ids.add(counsellorId);
            List<String> recipients = withAccess(instituteId, ids);
            if (recipients.isEmpty() && engineRepository != null && listId != null) {
                Set<String> fallback = new LinkedHashSet<>();
                for (EngagementEngine e : engineRepository.findByInstituteIdOrderByCreatedAtDesc(instituteId)) {
                    if (EngagementInterestHandover.handsOver(e) && listId.equals(EngagementInterestHandover.interestedListId(e))) {
                        fallback.addAll(notifyUserIds(e));
                    }
                }
                fallback.removeIf(i -> i == null || i.isBlank());
                recipients = withAccess(instituteId, fallback);
            }
            if (recipients.isEmpty()) {
                log.info("Message from handed-over lead {} but nobody to tell", leadRowId);
                return;
            }
            String who = leadName != null && !leadName.isBlank() ? leadName + " (" + contact + ")" : contact;
            String via = "EMAIL".equals(channel) ? "by email" : "on WhatsApp";
            String title = "Your interested lead wrote again: " + (leadName != null && !leadName.isBlank() ? leadName : contact);
            String body = who + " wrote " + via + ". The AI does not answer leads handed to a counsellor, so please "
                    + "reply to them yourself.\nTheir message: " + (text == null ? "" : text.trim());
            notificationService.createSystemAlertAnnouncement(instituteId, recipients, title, body, ACTOR,
                    "Engagement Engine", "ADMIN", null, "AUDIENCE_RESPONSE", leadRowId);
            sendEmail(instituteId, recipients, title, body);
        } catch (Exception e) {
            log.warn("Counsellor message alert failed for lead {}: {}", leadRowId, e.getMessage());
        }
    }

    private String personLabel(EngagementMember member) {
        return personLabel(contactResolver.resolve(List.of(member)).get(0));
    }

    private static String personLabel(Subject who) {
        if (who.getName() != null && !who.getName().isBlank()) return who.getName();
        return who.getPhone() != null ? who.getPhone() : "A lead";
    }

    /** The name with how to reach them: the phone, or the email for someone who only has that. */
    private static String withContact(Subject who) {
        String label = personLabel(who);
        boolean named = who.getName() != null && !who.getName().isBlank();
        if (!named && who.getPhone() != null) return label; // the label already is the phone
        String contact = who.getPhone() != null ? who.getPhone() : who.getEmail();
        return contact != null && !contact.isBlank() ? label + " (" + contact + ")" : label;
    }

    /** What an AI call produced needs a person now (a booked demo, a hot lead): same people, same channels. */
    public void notifyCallOutcome(EngagementEngine engine, EngagementMember member, String callResultId,
                                  String headline, String detail) {
        try {
            List<String> recipients = recipients(engine, member);
            if (recipients.isEmpty()) {
                log.info("Engine {} has a hot call outcome but nobody to tell", engine.getId());
                return;
            }
            Subject who = contactResolver.resolve(List.of(member)).get(0);
            String body = withContact(who) + " " + detail;
            sendAlert(engine, recipients, headline, body, "AI_CALL_RESULT", callResultId);
            sendEmail(engine, recipients, headline, body);
        } catch (Exception e) {
            log.warn("Call outcome alert failed for engine {}: {}", engine.getId(), e.getMessage());
        }
    }

    private void sendAlert(EngagementEngine engine, List<String> userIds, String title, String body,
                           String sourceKind, String sourceId) {
        try {
            notificationService.createSystemAlertAnnouncement(engine.getInstituteId(), userIds,
                    title, body, ACTOR, "Engagement Engine", "ADMIN", null, sourceKind, sourceId);
        } catch (Exception e) {
            log.warn("Team bell alert failed for engine {}: {}", engine.getId(), e.getMessage());
        }
    }

    private void sendEmail(EngagementEngine engine, List<String> userIds, String title, String body) {
        sendEmail(engine.getInstituteId(), userIds, title, body);
    }

    /** @return who an email went to (names, else addresses) */
    private List<String> sendEmail(String instituteId, List<String> userIds, String title, String body) {
        List<String> sent = new java.util.ArrayList<>();
        try {
            String html = "<p>" + HtmlUtils.htmlEscape(body).replace("\n", "<br>") + "</p>";
            for (UserDTO user : authService.getUsersFromAuthServiceByUserIds(userIds)) {
                if (user.getEmail() == null || user.getEmail().isBlank()) {
                    log.info("Team email skipped in institute {}: user {} has no email address", instituteId, user.getId());
                    continue;
                }
                try {
                    notificationService.sendHtmlEmailViaUnified(user.getEmail(), title, html,
                            instituteId, null, null, "UTILITY_EMAIL", "ENGAGEMENT_TEAM_ALERT");
                    sent.add(user.getFullName() != null && !user.getFullName().isBlank() ? user.getFullName() : user.getEmail());
                } catch (Exception e) {
                    log.warn("Team email to user {} failed in institute {}: {}", user.getId(), instituteId, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Team email failed in institute {}: {}", instituteId, e.getMessage());
        }
        return sent;
    }
}
