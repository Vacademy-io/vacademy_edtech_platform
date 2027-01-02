package vacademy.io.admin_core_service.features.engagement.report;

import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Advice;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.CallCause;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Card;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Health;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Pipeline;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.PositiveReply;
import vacademy.io.admin_core_service.features.engagement.report.EngagementActionCenter.Task;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static vacademy.io.admin_core_service.features.engagement.service.EngagementPointsOfContact.esc;

/**
 * Stage 7, plan H and M7: the morning email, the Action Center of the last 24 hours in the same order
 * as the page: what needs a person, the numbers, positive replies, demos, AI calls, what is stopped and
 * what to change. Plain HTML that survives every mail client.
 */
final class EngagementDailyEmail {

    private EngagementDailyEmail() {}

    record Mail(String title, String html) {}

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH);

    static final Map<String, String> CARD = Map.of(
            "interested", "Interested leads",
            "demosBooked", "Demos booked",
            "demosHeld", "Demos held",
            "demoResults", "Demo results entered",
            "replies", "Replies",
            "positiveReplies", "Positive replies",
            "whatsappPositive", "WhatsApp positive replies",
            "answered", "Positive replies answered",
            "won", "Won");

    static final Map<String, String> TASK = Map.of(
            "INTERESTED_NOT_CONTACTED", "Interested, not contacted",
            "SENSITIVE_REPLY", "Complaint or refund, needs a person",
            "UNANSWERED_REPLY", "Reply not answered",
            "DEMO_RESULT_PENDING", "Demo result not entered",
            "NO_NEXT_STEP", "Demo held, no next step");

    static final Map<String, String> BUCKET = Map.of(
            "TECHNICAL", "Technical fault (silence, caller not heard): not a pitch problem",
            "NO_CONVERSATION", "No conversation (voicemail, menu, nobody spoke)",
            "WRONG_PERSON", "Wrong person or number",
            "GREETING_HANGUP", "Hung up during the opening line",
            "PITCH_HANGUP", "Hung up during the pitch",
            "GOOD_NO_OUTCOME", "Long conversation, no outcome",
            "OUTCOME", "Interest, call-back or booking");

    static final Map<String, String> STAGE = Map.of(
            "AUTOPILOT_PAUSED", "Automatic sending is paused",
            "DECIDING", "Has decided nothing for 6 hours while people are due",
            "SENDING", "Messages are more than 6 hours late",
            "WHATSAPP_FAILING", "More than a fifth of WhatsApp messages failed",
            "AI_CALLS", "AI calls are waiting more than 2 hours to be dialled");

    static String advice(Advice a) {
        return switch (a.key()) {
            case "UPLOAD_PRICE_SHEET" -> a.count() + " people asked for pricing; " + a.affected()
                    + " got a holding reply because no price sheet is attached. Upload one to answer them right away.";
            case "UPLOAD_BROCHURE" -> a.count() + " people asked for details; " + a.affected()
                    + " got a holding reply. Upload a brochure or syllabus.";
            case "ADD_TO_BRIEF" -> a.affected() + " questions could not be answered from the brief. Add the answers to it.";
            case "ANSWER_REPLIES" -> a.count() + " positive replies are still waiting for an answer.";
            case "CONTACT_INTERESTED" -> a.count() + " interested leads have not been contacted by their counsellor.";
            case "CALLS_PITCH_HANGUP" -> a.count() + " of " + a.affected()
                    + " connected calls ended during the pitch. Shorten the opening and ask a question sooner.";
            case "CALLS_GREETING_HANGUP" -> a.count() + " of " + a.affected()
                    + " connected calls ended in the opening line. Change the greeting, or check the number is not flagged as spam.";
            case "CALLS_TECHNICAL" -> a.count() + " of " + a.affected()
                    + " connected calls had a technical fault. This is a platform problem; tell support.";
            default -> a.key();
        };
    }

    /** Null when the day had nothing at all to say (no engine did anything, nothing waits). */
    static Mail build(String instituteName, EngagementActionCenter ac, String dashboardUrl) {
        long activity = ac.headline().stream().mapToLong(Card::value).sum();
        if (activity == 0 && ac.needsYou().isEmpty() && ac.health().isEmpty()) return null;
        ZoneId zone = zone(ac.timezone());
        StringBuilder h = new StringBuilder();
        h.append("<div style=\"font-family:Arial,sans-serif;font-size:14px;color:#1f2937;max-width:680px\">");
        h.append("<h2 style=\"margin:0 0 4px\">Engagement: the last 24 hours</h2>");
        if (instituteName != null) h.append("<div style=\"color:#6b7280\">").append(esc(instituteName)).append("</div>");

        if (!ac.needsYou().isEmpty()) {
            section(h, "Needs you (" + ac.needsYou().size() + ")");
            h.append("<table cellpadding=\"6\" style=\"border-collapse:collapse;width:100%\">");
            for (Task t : ac.needsYou().subList(0, Math.min(ac.needsYou().size(), 25))) {
                h.append("<tr style=\"border-bottom:1px solid #e5e7eb\"><td><b>").append(esc(or(t.leadName(), "A lead")))
                        .append("</b><br><span style=\"color:#6b7280\">").append(esc(TASK.getOrDefault(t.kind(), t.kind())))
                        .append(t.detail() != null ? ": " + esc(t.detail()) : "").append("</span></td><td>")
                        .append(esc(or(t.ownerName(), "No owner"))).append("</td><td style=\"color:#6b7280\">")
                        .append(t.since() == null ? "" : WHEN.format(t.since().atZone(zone))).append("</td></tr>");
            }
            h.append("</table>");
            if (ac.needsYou().size() > 25) {
                h.append("<p style=\"color:#6b7280\">and ").append(ac.needsYou().size() - 25).append(" more on the dashboard.</p>");
            }
        }

        section(h, "Numbers");
        h.append("<table cellpadding=\"6\" style=\"border-collapse:collapse\">");
        for (Card c : ac.headline()) {
            h.append("<tr><td>").append(esc(CARD.getOrDefault(c.key(), c.key()))).append("</td><td><b>").append(c.value())
                    .append("</b></td><td style=\"color:#6b7280\">").append(change(c.value(), c.previous()))
                    .append(parts(c.parts())).append(c.warn() > 0 ? " <span style=\"color:#b91c1c\">⚠ " + c.warn() + "</span>" : "")
                    .append("</td></tr>");
        }
        h.append("</table>");

        if (!ac.positiveReplies().isEmpty()) {
            section(h, "Positive replies (" + ac.positiveReplies().size() + ")");
            h.append("<table cellpadding=\"6\" style=\"border-collapse:collapse;width:100%\">");
            for (PositiveReply p : ac.positiveReplies().subList(0, Math.min(ac.positiveReplies().size(), 20))) {
                h.append("<tr style=\"border-bottom:1px solid #e5e7eb\"><td>").append(esc(or(p.leadName(), "A lead")))
                        .append("</td><td>").append(esc(lower(p.channel()))).append("</td><td>")
                        .append(esc(p.label() == null ? "" : p.label().replace('_', ' '))).append("</td><td>")
                        .append(replyStatus(p.status())).append("</td><td>").append(esc(or(p.ownerName(), "")))
                        .append("</td></tr>");
            }
            h.append("</table>");
        }

        Pipeline d = ac.demoPipeline();
        if (d.booked() + d.held() + d.resultPending() + d.noNextStep() > 0) {
            section(h, "Demos");
            h.append("<p>Booked ").append(d.booked()).append(" · held ").append(d.held()).append(" · no-show ")
                    .append(d.noShow()).append(" · positive ").append(d.positive()).append(" · needs time ")
                    .append(d.needsTime()).append(" · proposal ").append(d.proposal()).append(" · won ").append(d.won())
                    .append("</p>");
            if (d.resultPending() + d.noNextStep() > 0) {
                h.append("<p style=\"color:#b91c1c\">⚠ Result not entered: ").append(d.resultPending())
                        .append(" · held with no next step: ").append(d.noNextStep()).append("</p>");
            }
        }

        if (!ac.callCauses().isEmpty()) {
            section(h, "AI calls: why they ended");
            h.append("<table cellpadding=\"6\" style=\"border-collapse:collapse\">");
            for (CallCause c : ac.callCauses()) {
                h.append("<tr><td>").append(esc(BUCKET.getOrDefault(c.bucket(), c.bucket()))).append("</td><td><b>")
                        .append(c.count()).append("</b></td><td style=\"color:#6b7280\">").append(c.share()).append("%</td></tr>");
            }
            h.append("</table>");
        }

        if (!ac.health().isEmpty()) {
            section(h, "Stopped or failing");
            h.append("<ul>");
            for (Health x : ac.health()) {
                h.append("<li>").append(x.engineName() != null ? "<b>" + esc(x.engineName()) + "</b>: " : "")
                        .append(esc(STAGE.getOrDefault(x.stage(), x.stage())))
                        .append(x.count() > 0 ? " (" + x.count() + ")" : "").append("</li>");
            }
            h.append("</ul>");
        }

        if (!ac.recommendations().isEmpty()) {
            section(h, "What to change");
            h.append("<ul>");
            for (Advice a : ac.recommendations()) h.append("<li>").append(esc(advice(a))).append("</li>");
            h.append("</ul>");
        }

        if (dashboardUrl != null) {
            h.append("<p style=\"margin-top:20px\"><a href=\"").append(esc(dashboardUrl))
                    .append("\" style=\"background:#2563eb;color:#fff;padding:10px 16px;border-radius:6px;text-decoration:none\">")
                    .append("Open the Action Center</a></p>");
        }
        h.append("</div>");
        String title = "Engagement today: " + (ac.needsYou().isEmpty() ? "nothing waiting"
                : ac.needsYou().size() == 1 ? "1 thing needs you" : ac.needsYou().size() + " things need you");
        return new Mail(title, h.toString());
    }

    private static void section(StringBuilder h, String title) {
        h.append("<h3 style=\"margin:20px 0 8px;font-size:15px\">").append(esc(title)).append("</h3>");
    }

    static String change(long now, long before) {
        if (before == 0) return now == 0 ? "" : "new";
        long pct = Math.round((now - before) * 100.0 / before);
        return (pct > 0 ? "+" : "") + pct + "% vs the day before";
    }

    private static String parts(Map<String, Long> parts) {
        if (parts == null || parts.isEmpty()) return "";
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, Long> e : parts.entrySet()) {
            if (e.getValue() == 0) continue;
            s.append(s.length() == 0 ? " · " : ", ").append(esc(lower(e.getKey()))).append(' ').append(e.getValue());
        }
        return s.toString();
    }

    private static String replyStatus(String status) {
        if ("SENT".equals(status)) return "answered by the AI";
        if ("DONE".equals(status)) return "handled";
        if ("OPEN".equals(status) || "ACKED".equals(status)) return "<span style=\"color:#b91c1c\">waiting</span>";
        return esc(lower(status));
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static String or(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s;
    }

    private static ZoneId zone(String tz) {
        try {
            return tz == null ? ZoneId.of("Asia/Kolkata") : ZoneId.of(tz);
        } catch (Exception e) {
            return ZoneId.of("Asia/Kolkata");
        }
    }
}
