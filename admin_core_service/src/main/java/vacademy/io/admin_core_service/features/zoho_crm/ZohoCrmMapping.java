package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The pure parts of the connector: phone numbers, host checks and the records written to Zoho. */
final class ZohoCrmMapping {

    static final String LEADS = "Leads";
    static final String CONTACTS = "Contacts";
    static final Set<String> MODULES = Set.of(LEADS, CONTACTS);

    /** Zoho's sign-in hosts. The callback names one; the client secret only ever goes to these. */
    static final Set<String> ACCOUNTS_HOSTS = Set.of("accounts.zoho.com", "accounts.zoho.in", "accounts.zoho.eu",
            "accounts.zoho.com.au", "accounts.zoho.com.cn", "accounts.zoho.jp", "accounts.zoho.sa",
            "accounts.zohocloud.ca");
    static final Set<String> API_HOSTS = Set.of("www.zohoapis.com", "www.zohoapis.in", "www.zohoapis.eu",
            "www.zohoapis.com.au", "www.zohoapis.com.cn", "www.zohoapis.jp", "www.zohoapis.sa", "www.zohoapis.ca");

    static final int MAX_NOTE = 8000;
    private static final int MAX_VARIABLE = 500;

    private ZohoCrmMapping() {
    }

    /** "https://host" when the URL is https on one of the hosts, else null. */
    static String trustedOrigin(String url, Set<String> hosts) {
        if (url == null || url.isBlank()) return null;
        try {
            URI u = URI.create(url.trim());
            boolean ok = "https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null && u.getUserInfo() == null
                    && (u.getPort() == -1 || u.getPort() == 443) && hosts.contains(u.getHost().toLowerCase());
            return ok ? "https://" + u.getHost().toLowerCase() : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * A CRM phone number in E.164, or null when it cannot be one. Numbers with + or 00 keep
     * their own country; others get the account's country code. Indian numbers must have
     * exactly ten digits, so a mistyped one is skipped instead of ringing a stranger.
     */
    static String toE164(String raw, String countryCode) {
        if (raw == null) return null;
        String s = raw.trim().replaceAll("[\\s\\-().\\u00A0]", "");
        if (s.startsWith("00")) s = "+" + s.substring(2);
        if (s.startsWith("+")) {
            if (!s.matches("^\\+[1-9][0-9]{7,14}$")) return null;
            return s.startsWith("+91") && s.length() != 13 ? null : s;
        }
        if (!s.matches("^[0-9]{6,15}$")) return null;
        if (s.startsWith("0")) s = s.substring(1);
        if ("91".equals(countryCode)) {
            if (s.length() == 12 && s.startsWith("91")) s = s.substring(2);
            return s.matches("^[1-9][0-9]{9}$") ? "+91" + s : null;
        }
        String full = s.startsWith(countryCode) && s.length() > 10 ? "+" + s : "+" + countryCode + s;
        return full.matches("^\\+[1-9][0-9]{7,14}$") ? full : null;
    }

    /** First usable number of the record: Mobile, then Phone. */
    static String phoneOf(JsonNode record, String countryCode) {
        for (String field : List.of("Mobile", "Phone")) {
            String p = toE164(text(record.path(field)), countryCode);
            if (p != null) return p;
        }
        return null;
    }

    static String nameOf(JsonNode record) {
        String first = text(record.path("First_Name"));
        String last = text(record.path("Last_Name"));
        String n = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
        return n.isEmpty() ? null : cut(n, 120);
    }

    /** Agent variables from the record, by the admin's {variable: Zoho field} map. Blanks are left out. */
    static Map<String, Object> variables(JsonNode record, Map<String, String> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        map.forEach((variable, field) -> {
            String v = text(record.path(field));
            if (v != null) out.put(variable, cut(v, MAX_VARIABLE));
        });
        return out;
    }

    /** A field as text: lookups give their name, multi-selects are joined. Null when empty. */
    static String text(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) return null;
        String s;
        if (n.isObject()) {
            s = n.path("name").asText("");
        } else if (n.isArray()) {
            StringBuilder b = new StringBuilder();
            n.forEach(x -> {
                String t = text(x);
                if (t != null) b.append(b.length() == 0 ? "" : ", ").append(t);
            });
            s = b.toString();
        } else {
            s = n.asText("");
        }
        s = s.trim();
        return s.isEmpty() ? null : s;
    }

    static Instant time(JsonNode n) {
        String s = text(n);
        try {
            return s == null ? null : OffsetDateTime.parse(s).toInstant();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ── What is written back. `call` is the public API's call object. ────────────

    static boolean connected(Map<String, Object> call) {
        return "completed".equals(call.get("status"));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> outcome(Map<String, Object> call) {
        return call.get("outcome") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    static Map<String, Object> note(String module, String recordId, Map<String, Object> call) {
        Map<String, Object> o = outcome(call);
        StringBuilder b = new StringBuilder();
        if (Boolean.TRUE.equals(call.get("test"))) line(b, "TEST CALL", "nobody was phoned");
        if (connected(call)) {
            Object result = o.get("disposition");
            line(b, "Result", result == null ? null : String.valueOf(result).replace('_', ' '));
            line(b, "Interest (1-10)", o.get("lead_rating"));
            line(b, "Summary", o.get("summary"));
            if (o.get("answers") instanceof Map<?, ?> answers) answers.forEach((q, a) -> {
                if (!"mock".equals(q)) line(b, questionLabel(String.valueOf(q)), a);
            });
            line(b, "Callback", o.get("callback_time_text"));
            line(b, "Next step", o.get("follow_up_note"));
            line(b, "Length (seconds)", call.get("duration_seconds"));
            if (o.isEmpty()) b.append("The call connected, but no summary is available.\n");
        } else {
            line(b, "Not connected", String.valueOf(call.get("status")).replace('_', ' '));
            line(b, "Reason", call.get("status_reason"));
        }
        line(b, "Call reference", call.get("id"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Parent_Id", Map.of("module", Map.of("api_name", module), "id", recordId));
        m.put("Note_Title", connected(call) ? "AI call" : "AI call: not connected");
        m.put("Note_Content", cut(b.toString().trim(), MAX_NOTE));
        return m;
    }

    /** The agent's question without its closing bracketed hint or question mark: "Budget (in rupees)?" → "Budget". */
    static String questionLabel(String q) {
        String s = q.strip().replaceFirst("[?:\\s]+$", "");
        int open = s.endsWith(")") ? s.lastIndexOf('(') : -1;
        if (open > 0) s = s.substring(0, open).replaceFirst("[?:\\s]+$", "");
        return s.isEmpty() ? q : s;
    }

    /** A completed call for the record's timeline. Zoho refuses a zero duration, so callers skip those. */
    static Map<String, Object> callActivity(String module, String recordId, String name, Map<String, Object> call) {
        int seconds = seconds(call);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Subject", cut("AI call" + (name == null ? "" : " with " + name), 250));
        m.put("Call_Type", "Outbound");
        Object at = call.get("dialed_at") != null ? call.get("dialed_at") : call.get("created_at");
        Instant start = at == null ? Instant.now() : Instant.parse(String.valueOf(at));
        // Zoho refuses a call that ends in the future. A test call "lasts" a minute but finishes at once.
        Instant latest = Instant.now().minusSeconds(seconds + 10L);
        if (start.isAfter(latest)) start = latest;
        m.put("Call_Start_Time", zohoTime(start));
        // Minutes and seconds: Zoho reads "10:00" back as 600 seconds, though its docs say HH:mm.
        m.put("Call_Duration", String.format("%02d:%02d", seconds / 60, seconds % 60));
        link(m, module, recordId);
        Object summary = outcome(call).get("summary");
        if (summary != null) m.put("Description", cut(String.valueOf(summary), 2000));
        return m;
    }

    static int seconds(Map<String, Object> call) {
        return call.get("duration_seconds") instanceof Number n ? n.intValue() : 0;
    }

    /** A follow-up task when the contact asked for one, else null. */
    static Map<String, Object> task(String module, String recordId, String name, Map<String, Object> call, ZoneId zone) {
        Map<String, Object> o = outcome(call);
        Object followUp = o.get("follow_up");
        boolean wanted = Boolean.TRUE.equals(o.get("callback_requested"))
                || "CALL".equals(followUp) || "CALL_LATER".equals(followUp);
        if (!connected(call) || !wanted) return null;
        LocalDate due = LocalDate.now(zone).plusDays(1);
        if (o.get("meeting") instanceof Map<?, ?> meeting && meeting.get("at") != null) {
            try {
                due = OffsetDateTime.parse(String.valueOf(meeting.get("at"))).atZoneSameInstant(zone).toLocalDate();
            } catch (RuntimeException ignored) {
                // Not a full timestamp: keep tomorrow, the note carries the words used.
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Subject", cut("Follow up" + (name == null ? "" : " with " + name) + " (AI call)", 250));
        m.put("Due_Date", due.toString());
        m.put("Status", "Not Started");
        link(m, module, recordId);
        Object note = o.get("follow_up_note");
        if (note != null) m.put("Description", cut(String.valueOf(note), 2000));
        return m;
    }

    /** The Zoho status the admin mapped this result to, or null to leave the record alone. */
    static String mappedStatus(Map<String, Object> call, Map<String, String> statusMap) {
        return mapped(call, statusMap);
    }

    /** What the admin chose for this call's result, or null when nothing. */
    static String mapped(Map<String, Object> call, Map<String, String> statusMap) {
        Object d = outcome(call).get("disposition");
        if (d == null || "failed".equals(outcome(call).get("call_quality"))) return null;
        for (Map.Entry<String, String> e : statusMap.entrySet()) {
            if (e.getKey().trim().equalsIgnoreCase(String.valueOf(d).trim())) {
                return e.getValue() == null || e.getValue().isBlank() ? null : e.getValue();
            }
        }
        return null;
    }

    // ── WhatsApp chats. `chat` is notification_service's flow outcome. ───────────

    static Instant instant(JsonNode n, Instant fallback) {
        try {
            return n.isNumber() ? Instant.ofEpochMilli((long) (n.asDouble() * 1000)) : Instant.parse(n.asText());
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /** The chat from message {@code from} on. The newest lines are kept when it is too long for a note. */
    static Map<String, Object> chatNote(String module, String recordId, JsonNode chat, int from) {
        StringBuilder b = new StringBuilder();
        if (from == 0) {
            chat.path("answers").forEach(a -> line(b, a.path("label").asText(), text(a.path("value"))));
            if (b.length() > 0) b.append('\n');
        }
        if (!chat.path("replied").asBoolean()) b.append("No reply yet.\n\n");
        StringBuilder talk = new StringBuilder();
        JsonNode messages = chat.path("messages");
        for (int i = from; i < messages.size(); i++) {
            String who = switch (messages.get(i).path("from").asText()) {
                case "CONTACT" -> "Customer";
                case "TEAM" -> "Team";
                default -> "Assistant";
            };
            line(talk, who, cut(text(messages.get(i).path("text")), 1000));
        }
        int room = MAX_NOTE - b.length() - 40;
        if (talk.length() > room) {
            int at = talk.indexOf("\n", talk.length() - room);
            b.append("(earlier messages left out)\n").append(talk, at < 0 ? talk.length() - room : at + 1, talk.length());
        } else {
            b.append(talk);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Parent_Id", Map.of("module", Map.of("api_name", module), "id", recordId));
        m.put("Note_Title", from == 0 ? "WhatsApp chat" : "WhatsApp chat (continued)");
        m.put("Note_Content", cut(b.toString().trim(), MAX_NOTE));
        return m;
    }

    static Map<String, Object> chatTask(String module, String recordId, String name, String message, LocalDate today) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Subject", cut("Reply on WhatsApp" + (name == null ? "" : " to " + name), 250));
        m.put("Due_Date", today.toString());
        m.put("Status", "Not Started");
        link(m, module, recordId);
        m.put("Description", cut("The WhatsApp assistant needs a person to take over. Reply from the WhatsApp inbox in Vacademy."
                + (message == null ? "" : "\n\nThey wrote: " + message), 2000));
        return m;
    }

    /** Answers the admin gave a Zoho field. */
    static Map<String, Object> answers(JsonNode answers, Map<String, String> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        answers.forEach(a -> {
            String field = map.get(a.path("key").asText());
            String value = text(a.path("value"));
            if (field != null && !field.isBlank() && value != null) out.put(field, value);
        });
        return out;
    }

    /** Contacts link through Who_Id; every other module through What_Id plus its name. */
    private static void link(Map<String, Object> m, String module, String recordId) {
        if (CONTACTS.equals(module)) {
            m.put("Who_Id", Map.of("id", recordId));
        } else {
            m.put("What_Id", Map.of("id", recordId));
            m.put("$se_module", module);
        }
    }

    static String zohoTime(Instant t) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                t.truncatedTo(ChronoUnit.SECONDS).atZone(ZoneId.of("Asia/Kolkata")).toOffsetDateTime());
    }

    private static void line(StringBuilder b, String label, Object value) {
        if (value == null || String.valueOf(value).isBlank()) return;
        b.append(label).append(": ").append(value).append('\n');
    }

    static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
