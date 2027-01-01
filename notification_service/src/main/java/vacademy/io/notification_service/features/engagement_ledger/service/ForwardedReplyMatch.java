package vacademy.io.notification_service.features.engagement_ledger.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A reply to an engine email that lost its thread: the lead forwarded our email to a colleague (or another
 * mailbox of theirs), who answered it in a new thread. Its In-Reply-To then points at the forward, not at our
 * email, so the usual parent link is empty. The quoted forward still names the address we wrote to and the
 * subject we used: an engine email to one of those addresses with that subject is the email it answers.
 */
final class ForwardedReplyMatch {

    private ForwardedReplyMatch() {
    }

    static final int MAX_ADDRESSES = 10;

    private static final Pattern ADDRESS = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PREFIX = Pattern.compile("(?i)^\\s*((re|fwd?|fw|aw|sv|wg)\\s*:\\s*)+");

    /** The subject without its Re: / Fwd: prefixes, lowercased, spaces collapsed; empty when none is left. */
    static String topic(String subject) {
        if (subject == null) return "";
        return PREFIX.matcher(subject).replaceAll("").replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    /**
     * The addresses the full email names, but the writer's and our mailbox's, each as written and lowercased
     * (outbound rows keep the case the sender passed), at most {@link #MAX_ADDRESSES} distinct ones.
     */
    static List<String> quotedAddresses(String fullBody, String from, String mailbox) {
        if (fullBody == null || fullBody.isBlank()) return List.of();
        String writer = from == null ? "" : from.trim().toLowerCase(Locale.ROOT);
        String ours = mailbox == null ? "" : mailbox.trim().toLowerCase(Locale.ROOT);
        Set<String> lower = new LinkedHashSet<>();
        Set<String> out = new LinkedHashSet<>();
        Matcher m = ADDRESS.matcher(fullBody);
        while (m.find() && lower.size() < MAX_ADDRESSES) {
            String raw = m.group().replaceAll("\\.+$", "");
            String low = raw.toLowerCase(Locale.ROOT);
            if (low.equals(writer) || low.equals(ours)) continue;
            lower.add(low);
            out.add(raw);
            out.add(low);
        }
        return new ArrayList<>(out);
    }

    /** One engine email to a quoted address: the action that sent it and its stored payload. */
    record Sent(String actionId, String payload) {}

    /** The action of the newest engine email whose subject is this reply's topic; null when none is. */
    static String pick(List<Sent> sent, String topic, ObjectMapper json) {
        if (topic == null || topic.isEmpty() || sent == null) return null;
        for (Sent s : sent) {
            if (s == null || s.actionId() == null || s.payload() == null) continue;
            try {
                JsonNode subject = json.readTree(s.payload()).path("subject");
                if (subject.isTextual() && topic.equals(topic(subject.asText()))) return s.actionId();
            } catch (Exception ignored) {
                // an unreadable payload answers nothing
            }
        }
        return null;
    }
}
