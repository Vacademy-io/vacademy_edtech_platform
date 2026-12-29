package vacademy.io.admin_core_service.features.live_class_api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute_api.service.ApiKeySecrets;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.Batch;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.ClassPage;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.ClassRow;
import vacademy.io.admin_core_service.features.live_session.util.TimezoneNormalizer;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.meeting.dto.MeetingRecordingDTO;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Live class recordings as the public API shows them. What is stored differs per platform
 * (session_schedules.provider_recordings_json, a list of {@link MeetingRecordingDTO}):
 * <ul>
 *   <li><b>Vacademy Meet</b> (BigBlueButton): files in our storage ({@code fileId}), usually two
 *       per class, "content" and "webcams". Older imported ones are only on YouTube.</li>
 *   <li><b>Zoom</b>: a play page with a passcode, deleted by Zoom at {@code expiresAt}, until the
 *       recording is copied to our storage; then a file.</li>
 *   <li><b>Google Meet</b>: a Drive page only people with access to that Drive file can open,
 *       until it is saved to our storage; then a file.</li>
 *   <li><b>Zoho</b>: a play page.</li>
 * </ul>
 * Never returned: the platforms' own download URLs (they need the platform's credentials) and
 * permanent URLs of our stored files. A stored file gets a link signed for a day, through the
 * private getter: the public-URL getter would copy the file to the public bucket.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassRecordingService {

    static final String ID_PREFIX = "rec_";
    private static final int ID_HASH_LENGTH = 16;
    /** {@link MediaService#getFileUrlById} signs for one day; the hour is a margin for its caches. */
    static final int LINK_VALID_HOURS = 23;
    /** Other stored values are meeting titles (imported recordings), not parts. */
    private static final Set<String> KNOWN_PARTS = Set.of("content", "webcams", "combined");

    private final ClassRecordingRepository repository;
    private final MediaService mediaService;
    private final ObjectMapper objectMapper;

    /** Classes that have recordings, newest first, without links. */
    public Map<String, Object> list(String instituteId, ClassRecordingRepository.Filter filter, int page, int size) {
        ClassPage found = repository.findWithRecordings(instituteId, filter, page, size);
        Map<String, List<Batch>> batches = repository.findBatches(
                found.rows().stream().map(ClassRow::sessionId).distinct().toList());
        List<Map<String, Object>> classes = new ArrayList<>();
        for (ClassRow row : found.rows()) {
            Map<String, Object> view = classView(row, batches.getOrDefault(row.sessionId(), List.of()));
            view.put("recordings", stored(row).stream().map(r -> recordingView(row, r)).toList());
            classes.add(view);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("page", page);
        out.put("page_size", size);
        out.put("total_classes", found.total());
        out.put("has_more", (long) (page + 1) * size < found.total());
        out.put("classes", classes);
        return out;
    }

    /** One class date with its recordings and a fresh link for each; an empty list when there is none yet. */
    public Map<String, Object> forClass(String instituteId, String classId) {
        ClassRow row = classRow(instituteId, classId);
        Map<String, Object> view = view(row);
        List<Map<String, Object>> recordings = new ArrayList<>();
        for (MeetingRecordingDTO r : stored(row)) {
            Map<String, Object> rv = recordingView(row, r);
            try {
                rv.put("link", link(r));
            } catch (LiveClassApiException e) {
                rv.put("link", null); // the other parts of the class still get theirs
            }
            recordings.add(rv);
        }
        view.put("recordings", recordings);
        return view;
    }

    /** One recording with a fresh link, and the class it belongs to. */
    public Map<String, Object> one(String instituteId, String recordingId) {
        int cut = recordingId.lastIndexOf('_');
        if (!recordingId.startsWith(ID_PREFIX) || cut < ID_PREFIX.length()) {
            throw notFound("recording");
        }
        ClassRow row = repository.findClass(instituteId, recordingId.substring(ID_PREFIX.length(), cut))
                .orElseThrow(() -> notFound("recording"));
        MeetingRecordingDTO rec = stored(row).stream()
                .filter(r -> publicId(row.classId(), r).equals(recordingId))
                .findFirst().orElseThrow(() -> notFound("recording"));
        Map<String, Object> out = recordingView(row, rec);
        out.put("link", link(rec));
        out.put("class", view(row));
        return out;
    }

    // ── Views ────────────────────────────────────────────────────────────────

    private Map<String, Object> view(ClassRow row) {
        return classView(row, repository.findBatches(List.of(row.sessionId())).getOrDefault(row.sessionId(), List.of()));
    }

    private static Map<String, Object> classView(ClassRow row, List<Batch> batches) {
        String zone = TimezoneNormalizer.normalize(row.timezone());
        OffsetDateTime starts = at(row.date(), row.startTime(), zone);
        OffsetDateTime ends = at(row.date(), row.endTime(), zone);
        if (starts != null && ends != null && ends.isBefore(starts)) {
            ends = at(LocalDate.parse(row.date()).plusDays(1).toString(), row.endTime(), zone); // past midnight
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("class_id", row.classId());
        m.put("session_id", row.sessionId());
        m.put("title", row.title());
        m.put("subject", row.subject());
        m.put("provider", ClassProvider.ofLinkType(row.linkType()).apiName);
        m.put("date", row.date());
        m.put("starts_at", iso(starts));
        m.put("ends_at", iso(ends));
        m.put("timezone", zone);
        m.put("batches", batches.stream().map(b -> {
            Map<String, Object> bm = new LinkedHashMap<>();
            bm.put("batch_id", b.id());
            bm.put("name", b.name());
            return bm;
        }).toList());
        return m;
    }

    private static Map<String, Object> recordingView(ClassRow row, MeetingRecordingDTO r) {
        String type = r.getType() == null ? "" : r.getType().trim().toLowerCase(Locale.ROOT);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("recording_id", publicId(row.classId(), r));
        // Zoom keeps an audio-only file (type audio_only) beside the video.
        m.put("part", type.startsWith("audio") ? "audio" : KNOWN_PARTS.contains(type) ? type : "full");
        m.put("status", status(r));
        m.put("duration_seconds", r.getDurationSeconds() > 0 ? r.getDurationSeconds() : null);
        m.put("recorded_at", instant(r.getStartTime()) == null ? null : instant(r.getStartTime()).toString());
        m.put("stored_on", source(r).apiName);
        // Set only while the platform will delete its copy (Zoom cloud).
        m.put("available_until", source(r) == Source.PROVIDER && instant(r.getExpiresAt()) != null
                ? instant(r.getExpiresAt()).toString() : null);
        return m;
    }

    // ── What a recording is and where it plays ───────────────────────────────

    /** Where the recording plays from, best first. */
    enum Source {
        FILE("vacademy"), YOUTUBE("youtube"), PROVIDER("provider"), NONE("none");

        final String apiName;

        Source(String apiName) {
            this.apiName = apiName;
        }
    }

    static Source source(MeetingRecordingDTO r) {
        // A legacy bug stored a URL as the file id; such a recording is not in our storage.
        if (has(r.getFileId()) && !r.getFileId().startsWith("http")) return Source.FILE;
        if (has(r.getYoutubeVideoUrl())) return Source.YOUTUBE;
        return has(r.getPlaybackUrl()) ? Source.PROVIDER : Source.NONE;
    }

    /** available | expired (the platform deleted its copy) | unavailable (nothing that can be played). */
    static String status(MeetingRecordingDTO r) {
        Source s = source(r);
        if (s == Source.NONE) return "unavailable";
        Instant until = s == Source.PROVIDER ? instant(r.getExpiresAt()) : null;
        return until != null && until.isBefore(Instant.now()) ? "expired" : "available";
    }

    /** Null when there is nothing to open (expired, unavailable). */
    private Map<String, Object> link(MeetingRecordingDTO r) {
        if (!"available".equals(status(r))) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        switch (source(r)) {
            case FILE -> {
                Instant expires = Instant.now().plus(LINK_VALID_HOURS, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
                m.put("type", "file");
                m.put("url", signed(r.getFileId()));
                m.put("expires_at", expires.toString());
            }
            case YOUTUBE -> {
                m.put("type", "youtube");
                m.put("url", r.getYoutubeVideoUrl());
                m.put("expires_at", null);
            }
            default -> {
                m.put("type", "page");
                m.put("url", r.getPlaybackUrl());
                m.put("expires_at", r.getExpiresAt());
                m.put("passcode", has(r.getPasscode()) ? r.getPasscode() : null);
            }
        }
        return m;
    }

    private String signed(String fileId) {
        String url = null;
        try {
            url = mediaService.getFileUrlById(fileId);
        } catch (RuntimeException e) {
            log.warn("live-class-api: could not sign file {}: {}", fileId, e.getMessage());
        }
        if (!has(url)) {
            throw new LiveClassApiException(HttpStatus.SERVICE_UNAVAILABLE, "link_unavailable",
                    "Could not make a link for this recording right now. Retry shortly.", null, 10);
        }
        return url;
    }

    private List<MeetingRecordingDTO> stored(ClassRow row) {
        if (!has(row.recordingsJson())) return List.of();
        try {
            List<MeetingRecordingDTO> all = objectMapper.readValue(row.recordingsJson(), new TypeReference<>() {
            });
            return all == null ? List.of() : all.stream().filter(java.util.Objects::nonNull).toList();
        } catch (Exception e) {
            log.warn("live-class-api: unreadable recordings on schedule {}: {}", row.classId(), e.getMessage());
            return List.of();
        }
    }

    /**
     * Stable across syncs and across the copy to our storage: built from the class date and the
     * platform's own recording id. That id is hashed because Google's contains slashes.
     */
    static String publicId(String classId, MeetingRecordingDTO r) {
        String own = has(r.getRecordingId()) ? r.getRecordingId()
                : has(r.getFileId()) ? r.getFileId() : r.getStartTime() + "|" + r.getType();
        return ID_PREFIX + classId + "_" + ApiKeySecrets.sha256Hex(own).substring(0, ID_HASH_LENGTH);
    }

    private ClassRow classRow(String instituteId, String classId) {
        return repository.findClass(instituteId, classId).orElseThrow(() -> notFound("class"));
    }

    private static LiveClassApiException notFound(String what) {
        return new LiveClassApiException(HttpStatus.NOT_FOUND, "not_found", "No such " + what + " in your institute.");
    }

    private static OffsetDateTime at(String date, String time, String zone) {
        if (date == null || time == null) return null;
        return LocalDate.parse(date).atTime(LocalTime.parse(time)).atZone(ZoneId.of(zone)).toOffsetDateTime();
    }

    private static String iso(OffsetDateTime t) {
        return t == null ? null : t.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private static Instant instant(String iso) {
        if (!has(iso)) return null;
        try {
            return OffsetDateTime.parse(iso).toInstant();
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    private static boolean has(String s) {
        return s != null && !s.isBlank();
    }
}
