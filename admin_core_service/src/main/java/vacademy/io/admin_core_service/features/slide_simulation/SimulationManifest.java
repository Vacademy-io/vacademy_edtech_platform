package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a Simulation slide holds as its content ({@code document_slide.data} and
 * {@code published_data} of kind SIMULATION): a small JSON that points at the simulation
 * page, one file kept by media-service, and says how it is used.
 *
 * <pre>
 * {"format": 1,
 *  "package": {"file_id", "file_name", "bytes", "version", "reports_steps", "uploaded_at"},
 *  "name", "summary", "minutes", "parts": [{"id", "label"}], "blocks": ["look", ...],
 *  "mode": "PRACTICE" | "ASSESSMENT", "max_attempts": 0..20,
 *  "review": {"name", "role", "reviewed_on", "show_to_learners",
 *             "file_id", "version", "recorded_by", "recorded_by_name", "recorded_at"}}
 * </pre>
 *
 * <p>Learners receive it, the draft and the published one, so nothing private belongs in it.
 * It carries no address: both apps make one from {@code package.file_id}, and the helper
 * they use hands back anything that starts with "http" unchanged. So a file id is a plain
 * id here or it is not there at all.
 *
 * <p>{@link #normalise} is the only way one is written: the server stores its own copy of
 * what was sent, and the last five fields of {@code review} are its own (who recorded the
 * sign-off, when, and for which file). {@link #parse} reads a stored one and never fails.
 *
 * @param pkg     the simulation page, or null while a draft has none
 * @param minutes how long it takes, or null when nobody said
 * @param parts   the parts inside the page that a learner plays one at a time; may be none
 */
public record SimulationManifest(PackageFile pkg, String name, String summary, Integer minutes, List<Part> parts,
                                 List<String> blocks, String mode, int maxAttempts, Review review) {

    public static final String KIND = "SIMULATION";
    public static final String PRACTICE = "PRACTICE";
    public static final String ASSESSMENT = "ASSESSMENT";
    static final int MAX_CHARS = 20_000;
    static final int MAX_PARTS = 50;
    static final int MAX_ATTEMPTS = 20;
    /** The largest whole number every app reads back exactly. */
    static final long MAX_BYTES = 9_007_199_254_740_991L;

    static final String UNREADABLE = "The simulation could not be read. Reload the page and try again.";
    static final String TOO_LONG = "The simulation details are too long. Shorten the summary or the part names.";
    static final String BAD_FORMAT = "This simulation format is not supported.";
    static final String NO_PACKAGE = "Upload the simulation page before you publish.";
    static final String BAD_FILE = "The simulation page is not valid. Upload it again.";
    static final String BAD_VERSION = "The version must be text of up to 40 letters, digits, dots, dashes or "
            + "underscores.";
    static final String BAD_PART_ID = "Each part needs an id of 1 to 80 characters.";
    static final String SAME_PART_ID = "Two parts have the same id.";
    static final String TOO_MANY_PARTS = "A simulation can list at most " + MAX_PARTS + " parts.";
    static final String BAD_MINUTES = "Minutes must be a whole number from 1 to 600.";
    static final String BAD_ATTEMPTS = "Attempts must be a whole number from 0 to " + MAX_ATTEMPTS + ".";
    static final String BAD_DAY = "The date of the review must look like 2026-12-24.";
    static final String NO_ONE_TO_RECORD = "Sign in again to record the sign-off.";

    private static final Pattern FILE_ID = Pattern.compile("[A-Za-z0-9-]{8,80}");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9._-]{1,40}");
    private static final Pattern NOT_VERSION = Pattern.compile("[^A-Za-z0-9._-]+");
    private static final Pattern DAY = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    /** A time as the apps write it, such as 2026-12-24T13:00:00.000Z. */
    private static final Pattern UPLOADED_AT = Pattern.compile("[0-9A-Za-z:.+-]{0,40}");
    /** In the order they are written. */
    private static final List<String> BLOCKS = List.of("look", "say", "decide", "point", "amount", "step", "control");
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final SimulationManifest EMPTY = new SimulationManifest(null, "", "", null, List.of(), List.of(),
            PRACTICE, 0, Review.NONE);

    /** The simulation page. Apps turn {@code fileId} into its address. */
    public record PackageFile(String fileId, String fileName, long bytes, String version, boolean reportsSteps,
                              String uploadedAt) {
    }

    public record Part(String id, String label) {
    }

    /**
     * An expert's sign-off. The first four fields are what staff type; the other five say
     * which file it was recorded for, by whom and when, and only the server sets them.
     */
    public record Review(String name, String role, String reviewedOn, boolean showToLearners, String fileId,
                         String version, String recordedBy, String recordedByName, String recordedAt) {

        static final Review NONE = new Review("", "", "", false, "", "", "", "", "");

        private Review recorded(String fileId, String version, String by, String byName, String at) {
            return new Review(name, role, reviewedOn, showToLearners, fileId, version, by, byName, at);
        }

        private boolean sameSignOffAs(Review other) {
            return name.equals(other.name) && role.equals(other.role) && reviewedOn.equals(other.reviewedOn);
        }
    }

    /** Who is saving, and when: what a recorded sign-off is stamped with. */
    public record Stamp(String userId, String displayName, Instant now) {
    }

    /** The JSON to store, or the reason the manifest was refused. Exactly one of the two is set. */
    public record Normalised(String json, String problem) {

        public boolean ok() {
            return problem == null;
        }

        private static Normalised refused(String problem) {
            return new Normalised(null, problem);
        }
    }

    // ── what the service asks ────────────────────────────────────────────────

    public boolean assessment() {
        return ASSESSMENT.equals(mode);
    }

    /** A limit on attempts applies: an assessment with a number set. */
    public boolean limitsAttempts() {
        return assessment() && maxAttempts > 0;
    }

    public boolean listsParts() {
        return !parts.isEmpty();
    }

    public boolean lists(String partId) {
        return partId != null && parts.stream().anyMatch(p -> p.id().equals(partId));
    }

    // ── reading ──────────────────────────────────────────────────────────────

    /** A stored manifest. Never fails: text that is not one, or no text at all, reads as an empty manifest. */
    public static SimulationManifest parse(String json) {
        if (json == null || json.isBlank()) return EMPTY;
        try {
            JsonNode root = MAPPER.readTree(json);
            return root != null && root.isObject() ? new Reader(false).manifest(root) : EMPTY;
        } catch (Exception e) {
            return EMPTY;
        }
    }

    /**
     * Checks a manifest that is about to be saved and gives the JSON to store in its place:
     * the known fields in a fixed order, anything else dropped. Text is trimmed the way the
     * staff app trims it and is otherwise kept or refused, never reworded: that app takes
     * the stored copy for its own edit only while the two read the same.
     *
     * @param incoming   what the client sent
     * @param stored     the manifest the slide holds now, or null when it holds none
     * @param who        the person saving; a sign-off is recorded only for a known person
     * @param forPublish learners will get this one, so it must have its page
     */
    public static Normalised normalise(String incoming, String stored, Stamp who, boolean forPublish) {
        if (incoming == null || incoming.isBlank()) return Normalised.refused(forPublish ? NO_PACKAGE : UNREADABLE);
        if (incoming.length() > MAX_CHARS) return Normalised.refused(TOO_LONG);
        JsonNode root;
        try {
            root = MAPPER.readTree(incoming);
        } catch (Exception e) {
            return Normalised.refused(UNREADABLE);
        }
        if (root == null || !root.isObject()) return Normalised.refused(UNREADABLE);
        if (whole(root.get("format"), 1, 1) == null) return Normalised.refused(BAD_FORMAT);
        String json;
        try {
            SimulationManifest sent = new Reader(true).manifest(root);
            if (forPublish && sent.pkg() == null) return Normalised.refused(NO_PACKAGE);
            JsonNode confirm = root.path("review").path("confirm");
            json = sent.withReview(sent.signOff(confirm.isBoolean() && confirm.asBoolean(), parse(stored).review(),
                    who)).toJson();
        } catch (Problem p) {
            return Normalised.refused(p.getMessage());
        }
        // What is stored must pass this same check when it is published later as it stands.
        return json.length() > MAX_CHARS ? Normalised.refused(TOO_LONG) : new Normalised(json, null);
    }

    /**
     * The sign-off to store. Its record (file, version, who, when) is never taken from the
     * client: it is written now when staff ask for that, kept while the name, role and date
     * are the ones it was recorded for, and emptied otherwise.
     */
    private Review signOff(boolean confirm, Review stored, Stamp who) {
        if (confirm && !review.name().isEmpty() && pkg != null) {
            if (who == null || who.userId() == null || who.userId().isBlank() || who.now() == null) {
                throw new Problem(NO_ONE_TO_RECORD);
            }
            return review.recorded(pkg.fileId(), pkg.version(), who.userId(), personName(who.displayName()),
                    who.now().truncatedTo(ChronoUnit.SECONDS).toString());
        }
        if (review.sameSignOffAs(stored)) {
            return review.recorded(stored.fileId(), stored.version(), stored.recordedBy(), stored.recordedByName(),
                    stored.recordedAt());
        }
        return review;
    }

    private SimulationManifest withReview(Review signOff) {
        return new SimulationManifest(pkg, name, summary, minutes, parts, blocks, mode, maxAttempts, signOff);
    }

    /** The fields in the order they are always written. */
    String toJson() {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("format", 1);
        if (pkg != null) {
            out.putObject("package").put("file_id", pkg.fileId()).put("file_name", pkg.fileName())
                    .put("bytes", pkg.bytes()).put("version", pkg.version())
                    .put("reports_steps", pkg.reportsSteps()).put("uploaded_at", pkg.uploadedAt());
        }
        out.put("name", name);
        out.put("summary", summary);
        if (minutes != null) out.put("minutes", minutes.intValue());
        ArrayNode partList = out.putArray("parts");
        for (Part p : parts) partList.addObject().put("id", p.id()).put("label", p.label());
        ArrayNode blockList = out.putArray("blocks");
        blocks.forEach(blockList::add);
        out.put("mode", mode);
        out.put("max_attempts", maxAttempts);
        out.putObject("review").put("name", review.name()).put("role", review.role())
                .put("reviewed_on", review.reviewedOn()).put("show_to_learners", review.showToLearners())
                .put("file_id", review.fileId()).put("version", review.version())
                .put("recorded_by", review.recordedBy()).put("recorded_by_name", review.recordedByName())
                .put("recorded_at", review.recordedAt());
        return out.toString();
    }

    /** Why a manifest that is being saved was refused, in words for the person saving. */
    private static final class Problem extends RuntimeException {
        Problem(String message) {
            super(message, null, false, false);
        }
    }

    /**
     * Reads the fields one way for both uses. Saving is strict: a value that breaks a rule
     * refuses the whole manifest. Reading what is stored is not: the same value is left out
     * or stands in as its default, as the apps' own readers do.
     */
    private static final class Reader {

        private final boolean strict;

        Reader(boolean strict) {
            this.strict = strict;
        }

        private <T> T refuse(String problem, T otherwise) {
            if (strict) throw new Problem(problem);
            return otherwise;
        }

        SimulationManifest manifest(JsonNode root) {
            JsonNode mode = root.get("mode");
            return new SimulationManifest(pkg(root.get("package")), line(root.get("name"), 120, "The name"),
                    line(root.get("summary"), 600, "The summary"), minutes(root.get("minutes")),
                    List.copyOf(parts(root.get("parts"))), blocks(root.get("blocks")),
                    mode != null && mode.isTextual() && ASSESSMENT.equals(mode.asText()) ? ASSESSMENT : PRACTICE,
                    maxAttempts(root.get("max_attempts")), review(root.get("review")));
        }

        /** No page, and a page with no file yet, are the same thing: a draft that has none. */
        private PackageFile pkg(JsonNode n) {
            if (absent(n)) return null;
            if (!n.isObject()) return refuse(BAD_FILE, null);
            JsonNode id = n.get("file_id");
            if (absent(id) || (id.isTextual() && id.asText().isEmpty())) return null;
            if (!id.isTextual() || !isFileId(id.asText())) return refuse(BAD_FILE, null);
            return new PackageFile(id.asText(), line(n.get("file_name"), 200, "The file name"), bytes(n.get("bytes")),
                    version(n.get("version")), isTrue(n.get("reports_steps")), uploadedAt(n.get("uploaded_at")));
        }

        private long bytes(JsonNode n) {
            if (absent(n)) return 0;
            Long v = whole(n, 0, MAX_BYTES);
            return v != null ? v : refuse("The file size is not valid.", 0L);
        }

        /** Saved as text only: a number reads differently from one app to the next (1.50, 1e3). */
        private String version(JsonNode n) {
            if (absent(n)) return "1";
            boolean readable = n.isTextual() || (!strict && n.isNumber());
            if (!readable) return refuse(BAD_VERSION, "1");
            String v = trim(n.asText());
            if (v.isEmpty()) return "1";
            if (VERSION.matcher(v).matches()) return v;
            String mended = NOT_VERSION.matcher(v).replaceAll("-");
            return refuse(BAD_VERSION, mended.substring(0, Math.min(40, mended.length())));
        }

        private String uploadedAt(JsonNode n) {
            if (absent(n)) return "";
            String problem = "The upload time is not valid.";
            if (!n.isTextual()) return refuse(problem, "");
            String at = n.asText();
            return UPLOADED_AT.matcher(at).matches() ? at : refuse(problem, at.substring(0, Math.min(40, at.length())));
        }

        private Integer minutes(JsonNode n) {
            if (absent(n)) return null;
            Long v = whole(n, 1, 600);
            return v != null ? Integer.valueOf(v.intValue()) : refuse(BAD_MINUTES, null);
        }

        private List<Part> parts(JsonNode n) {
            List<Part> out = new ArrayList<>();
            if (absent(n)) return out;
            if (!n.isArray()) return refuse("The parts could not be read.", out);
            Set<String> seen = new HashSet<>();
            for (JsonNode item : n) {
                if (out.size() == MAX_PARTS) return refuse(TOO_MANY_PARTS, out);
                String id = partId(item.get("id"));
                if (id == null) continue;
                if (seen.add(id)) {
                    out.add(new Part(id, line(item.get("label"), 200, "A part name")));
                } else {
                    refuse(SAME_PART_ID, null);
                }
            }
            return out;
        }

        /**
         * A part's id is matched against the part a page reports. So its edges are trimmed
         * and an id that still breaks a rule is refused, never cut or changed: a changed id
         * would match nothing.
         */
        private String partId(JsonNode n) {
            if (n == null || !n.isTextual()) return refuse(BAD_PART_ID, null);
            String id = trim(n.asText());
            if (id.isEmpty() || id.length() > 80) return refuse(BAD_PART_ID, null);
            return plain(id) ? id : refuse("A part id has a character that cannot be used.", null);
        }

        /** Words this server does not know are left out. */
        private static List<String> blocks(JsonNode n) {
            Set<String> sent = new HashSet<>();
            if (n != null && n.isArray()) {
                for (JsonNode b : n) if (b.isTextual()) sent.add(b.asText());
            }
            return BLOCKS.stream().filter(sent::contains).toList();
        }

        private int maxAttempts(JsonNode n) {
            if (absent(n)) return 0;
            Long v = whole(n, 0, MAX_ATTEMPTS);
            if (v != null) return v.intValue();
            long nearest = n.isNumber() ? Math.round(Math.max(0, Math.min(MAX_ATTEMPTS, n.asDouble()))) : 0;
            return refuse(BAD_ATTEMPTS, (int) nearest);
        }

        private Review review(JsonNode n) {
            if (absent(n)) return Review.NONE;
            if (!n.isObject()) return refuse("The expert sign-off could not be read.", Review.NONE);
            Review typed = new Review(line(n.get("name"), 120, "The name of the expert"),
                    line(n.get("role"), 160, "The role of the expert"), day(n.get("reviewed_on")),
                    isTrue(n.get("show_to_learners")), "", "", "", "", "");
            // The record is read from what this server stored, never from what a client sends.
            return strict ? typed : typed.recorded(kept(n.get("file_id")), kept(n.get("version")),
                    kept(n.get("recorded_by")), kept(n.get("recorded_by_name")), kept(n.get("recorded_at")));
        }

        private String day(JsonNode n) {
            if (absent(n)) return "";
            if (!n.isTextual()) return refuse(BAD_DAY, "");
            String day = n.asText();
            if (day.isEmpty()) return "";
            if (!DAY.matcher(day).matches()) return refuse(BAD_DAY, "");
            try {
                LocalDate.parse(day);
                return day;
            } catch (DateTimeException notADate) {
                return refuse(BAD_DAY, "");
            }
        }

        /** One line of text, at most {@code max} characters; nothing there reads as "". */
        private String line(JsonNode n, int max, String what) {
            if (absent(n)) return "";
            if (!n.isTextual()) return refuse(what + " must be text.", "");
            String s = oneLine(n.asText());
            if (s.length() > max) {
                return refuse(what + " can be at most " + max + " characters.", trim(s.substring(0, max)));
            }
            return plain(s) ? s : refuse(what + " has a character that cannot be used.", s);
        }

        private static String kept(JsonNode n) {
            return n != null && n.isTextual() ? n.asText() : "";
        }

        private static boolean isTrue(JsonNode n) {
            return n != null && n.isBoolean() && n.asBoolean();
        }

        private static boolean absent(JsonNode n) {
            return n == null || n.isNull() || n.isMissingNode();
        }
    }

    /** A media-service file id. A web address never passes, nor anything the apps would open as one. */
    static boolean isFileId(String id) {
        return id != null && FILE_ID.matcher(id).matches() && !id.regionMatches(true, 0, "http", 0, 4);
    }

    /**
     * What the apps count as a space: JavaScript's list, which is not Java's (it has the
     * no-break space and the byte order mark). Both sides must trim alike, or the staff app
     * would see its own saved text as somebody else's change.
     */
    private static boolean isSpace(char c) {
        return c == ' ' || (c >= 0x09 && c <= 0x0D) || c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A)
                || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000 || c == 0xFEFF;
    }

    static String trim(String s) {
        int from = 0;
        int to = s.length();
        while (from < to && isSpace(s.charAt(from))) from++;
        while (to > from && isSpace(s.charAt(to - 1))) to--;
        return s.substring(from, to);
    }

    /** One line: every run of spaces and line breaks becomes one space, and the edges are trimmed. */
    static String oneLine(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean gap = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isSpace(c)) {
                gap = true;
                continue;
            }
            if (gap && out.length() > 0) out.append(' ');
            gap = false;
            out.append(c);
        }
        return out.toString();
    }

    /** No control character and no half of a two-unit character: text every app and the database can hold. */
    private static boolean plain(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isISOControl(c)) return false;
            if (Character.isHighSurrogate(c)) {
                if (i + 1 == s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) return false;
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    /** The name of the person recording a sign-off, fit to store; "" when it is not known. */
    private static String personName(String name) {
        if (name == null) return "";
        String line = oneLine(name);
        if (!plain(line)) return "";
        if (line.length() <= 120) return line;
        return trim(line.substring(0, Character.isHighSurrogate(line.charAt(119)) ? 119 : 120));
    }

    /** The value as a whole number within the range, or null when it is not one. */
    private static Long whole(JsonNode n, long min, long max) {
        if (n == null || !n.isNumber() || !n.canConvertToLong()) return null;
        if (!n.isIntegralNumber() && n.doubleValue() != Math.rint(n.doubleValue())) return null;
        long v = n.asLong();
        return v < min || v > max ? null : v;
    }
}
