package vacademy.io.media_service.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;
import vacademy.io.media_service.service.LessonFileService;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who may get a link to a file in one of the private folders (submissions, checked copies, class
 * recordings, Inbox attachments). Asked before a link is handed out, on top of
 * {@link MediaFileReadGuard}.
 *
 * <p>Allowed:
 * <ul>
 *   <li>a platform super admin;</li>
 *   <li>the learner whose submission or checked copy it is, and the uploader;</li>
 *   <li>staff of an institute the file belongs to (the learner's institute, the class's, or the
 *       course's that shows it);</li>
 *   <li>for class recordings, any member of the class's or the course's institute;</li>
 *   <li>Inbox attachments: staff of the institute whose folder it is;</li>
 *   <li>lesson files ({@link LessonFileService#PREFIX}): members of any institute that uploaded the
 *       file or has a course that uses it, and anyone enrolled in or teaching such a course (a
 *       partner's student may hold no role in the course's own institute). A file nobody is
 *       recorded as owning stays open to signed-in callers.</li>
 * </ul>
 * Who a file belongs to comes from admin-core and is cached; when that lookup fails, the link is
 * allowed (and logged), so an admin-core hiccup never stops a class recording from playing.
 *
 * <p>{@code security.media.person-check.mode}: {@code off}, {@code log} (writes
 * {@code MEDIA_PERSON_CHECK_WOULD_REFUSE} and allows) or {@code enforce} (default,
 * {@code MEDIA_PERSON_CHECK_REFUSED}).
 */
@Slf4j
@Component
public class PersonFileCheck {

    enum Mode { OFF, LOG, ENFORCE }

    record Owners(Set<String> ownerUserIds, Set<String> ownerInstituteIds,
                  Set<String> sessionInstituteIds, Set<String> courseInstituteIds) {
        static Owners of(Map<String, Set<String>> m) {
            return new Owners(lower(m.get("ownerUserIds")), lower(m.get("ownerInstituteIds")),
                    lower(m.get("sessionInstituteIds")), lower(m.get("courseInstituteIds")));
        }

        private static Set<String> lower(Collection<String> c) {
            return c == null ? Set.of() : c.stream().filter(s -> s != null && !s.isBlank())
                    .map(s -> s.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        }
    }

    /** Looks up who a file belongs to; empty when the lookup could not be made. */
    interface OwnerSource {
        Optional<Owners> ownersOf(String fileId);
    }

    /** Whether a person is enrolled in, or teaches, a course that uses the file; empty when unknown. */
    interface CourseMemberSource {
        Optional<Boolean> isMember(String fileId, String userId);
    }

    private static final Set<String> RECORDING_SOURCES =
            Set.of("GOOGLE_MEET_RECORDING", "ZOOM_RECORDING", "BBB_RECORDING");
    private static final Set<String> STAFF_FOLDER_SOURCES = Set.of("WHATSAPP_INBOX");

    private final Mode mode;
    private final Set<String> sources;
    private final PrivateMediaAccessRepository accessRepository;
    private OwnerSource ownerSource;
    private CourseMemberSource courseMemberSource;

    @Autowired(required = false)
    private InternalClientUtils internalClientUtils;

    @Autowired(required = false)
    private MediaFileReadGuard readGuard;

    @Value("${security.media.person-check.admin-core-base-url:${ADMIN_CORE_SERVICE_BASE_URL:}}")
    private String adminCoreBaseUrl;

    @Value("${spring.application.name:media_service}")
    private String clientName;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Cache<String, Owners> owners = Caffeine.newBuilder()
            .maximumSize(20_000).expireAfterWrite(Duration.ofMinutes(10)).build();

    @Autowired
    public PersonFileCheck(@Value("${security.media.person-check.mode:enforce}") String mode,
                           @Value("${security.media.person-check.sources:ASSIGNMENT,CHECKED_ASSIGNMENT,"
                                   + "GOOGLE_MEET_RECORDING,ZOOM_RECORDING,BBB_RECORDING,WHATSAPP_INBOX}") String sources,
                           PrivateMediaAccessRepository accessRepository) {
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = "off".equals(m) ? Mode.OFF : "enforce".equals(m) ? Mode.ENFORCE : Mode.LOG;
        this.sources = Arrays.stream((sources == null ? "" : sources).split(","))
                .map(s -> s.trim().toUpperCase(Locale.ROOT)).filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.accessRepository = accessRepository;
        this.ownerSource = this::fetchOwners;
        this.courseMemberSource = this::fetchCourseMember;
    }

    void setCourseMemberSource(CourseMemberSource courseMemberSource) {
        this.courseMemberSource = courseMemberSource;
    }

    void setOwnerSource(OwnerSource ownerSource) {
        this.ownerSource = ownerSource;
    }

    /** True when the file is one this check covers. */
    public boolean covers(FileMetadata file) {
        return mode != Mode.OFF && file != null && (isLessonFile(file) || file.getSource() != null
                && sources.contains(file.getSource().trim().toUpperCase(Locale.ROOT)));
    }

    private static boolean isLessonFile(FileMetadata file) {
        return file.getKey() != null && file.getKey().startsWith(LessonFileService.PREFIX);
    }

    /**
     * @return false only when the link must be refused (enforce mode and no reason to allow)
     */
    public boolean allow(String route, FileMetadata file, HttpServletRequest request) {
        if (!covers(file) || (readGuard != null && readGuard.isInternalClientRequest(request))) {
            return true;
        }
        PrivateMediaAccessPolicy.Caller caller = MediaFileReadGuard.callerOf(request);
        String reason = refusal(file, caller);
        if (reason == null) {
            return true;
        }
        boolean refuse = mode == Mode.ENFORCE && !"lookup_failed".equals(reason);
        log.warn("{} route={} reason={} source={} file={} user={}",
                refuse ? "MEDIA_PERSON_CHECK_REFUSED" : "MEDIA_PERSON_CHECK_WOULD_REFUSE", route, reason,
                safe(file.getSource()), safe(file.getId()), safe(caller == null ? null : caller.userId()));
        return !refuse;
    }

    /** Null when the caller may have a link, else why not. */
    String refusal(FileMetadata file, PrivateMediaAccessPolicy.Caller caller) {
        if (caller == null || caller.userId() == null || caller.userId().isBlank()) {
            return "not_signed_in";
        }
        if (caller.superAdmin()) {
            return null;
        }
        if (isLessonFile(file)) {
            return lessonRefusal(file, caller);
        }
        String source = file.getSource().trim().toUpperCase(Locale.ROOT);
        if (STAFF_FOLDER_SOURCES.contains(source)) {
            String folder = file.getSourceId() == null ? null : file.getSourceId().trim();
            return folder != null && caller.isStaffIn(folder) ? null : "not_staff";
        }
        String userId = caller.userId().trim().toLowerCase(Locale.ROOT);

        // The uploader, and staff of the institute recorded at upload.
        String key = file.getKey() == null ? "" : file.getKey().trim();
        if (!key.isEmpty()) {
            for (PrivateMediaAccess g : accessRepository.findByObjectKeyIn(List.of(key))) {
                if (g.getOwnerUserId() != null && g.getOwnerUserId().trim().equalsIgnoreCase(userId)) {
                    return null;
                }
                if (g.getInstituteId() != null && caller.isStaffIn(g.getInstituteId().trim())) {
                    return null;
                }
            }
        }

        Optional<Owners> found = file.getId() == null ? Optional.empty() : ownersCached(file.getId());
        if (found.isEmpty()) {
            return "lookup_failed";
        }
        Owners o = found.get();
        if (o.ownerUserIds().contains(userId)) {
            return null;
        }
        for (Set<String> institutes : List.of(o.ownerInstituteIds(), o.sessionInstituteIds(), o.courseInstituteIds())) {
            if (institutes.stream().anyMatch(caller::isStaffIn)) {
                return null;
            }
        }
        if (RECORDING_SOURCES.contains(source)
                && (o.sessionInstituteIds().stream().anyMatch(caller::hasRoleIn)
                    || o.courseInstituteIds().stream().anyMatch(caller::hasRoleIn))) {
            return null;
        }
        boolean referenced = !o.ownerUserIds().isEmpty() || !o.sessionInstituteIds().isEmpty()
                || !o.courseInstituteIds().isEmpty();
        return referenced ? "not_owner" : "not_referenced";
    }

    private String lessonRefusal(FileMetadata file, PrivateMediaAccessPolicy.Caller caller) {
        String key = file.getKey().trim();
        String uploadedFor = PrivateMediaKey.instituteOf(key);
        if (uploadedFor != null && caller.hasRoleIn(uploadedFor)) {
            return null;
        }
        boolean ownerKnown = uploadedFor != null;
        for (PrivateMediaAccess g : accessRepository.findByObjectKeyIn(List.of(key))) {
            if (g.getOwnerUserId() != null && g.getOwnerUserId().trim().equalsIgnoreCase(caller.userId().trim())) {
                return null;
            }
            if (g.getInstituteId() != null && !g.getInstituteId().isBlank()) {
                ownerKnown = true;
                if (caller.hasRoleIn(g.getInstituteId().trim())) {
                    return null;
                }
            }
        }
        Optional<Owners> found = file.getId() == null ? Optional.empty() : ownersCached(file.getId());
        if (found.isEmpty()) {
            return "lookup_failed";
        }
        Set<String> courses = found.get().courseInstituteIds();
        if (courses.stream().anyMatch(caller::hasRoleIn) || (courses.isEmpty() && !ownerKnown)) {
            return null;
        }
        Optional<Boolean> member = courseMemberSource.isMember(file.getId(), caller.userId());
        return member.isEmpty() ? "lookup_failed" : member.get() ? null : "other_institute";
    }

    private Optional<Owners> ownersCached(String fileId) {
        Owners cached = owners.getIfPresent(fileId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<Owners> fetched = ownerSource.ownersOf(fileId);
        fetched.ifPresent(o -> owners.put(fileId, o));
        return fetched;
    }

    private Optional<Owners> fetchOwners(String fileId) {
        if (internalClientUtils == null || adminCoreBaseUrl == null || adminCoreBaseUrl.isBlank()) {
            return Optional.empty();
        }
        try {
            String route = "/admin-core-service/internal/media-file-owner/v1?fileId="
                    + URLEncoder.encode(fileId, StandardCharsets.UTF_8);
            ResponseEntity<String> response = internalClientUtils.makeHmacRequestWithEncodedRoute(
                    clientName, HttpMethod.GET.name(), adminCoreBaseUrl, route, null);
            if (response == null || !response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return Optional.empty();
            }
            return Optional.of(Owners.of(objectMapper.readValue(response.getBody(),
                    new TypeReference<Map<String, Set<String>>>() {})));
        } catch (Exception e) {
            log.warn("Could not look up who file {} belongs to: {}", safe(fileId), e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<Boolean> fetchCourseMember(String fileId, String userId) {
        if (internalClientUtils == null || adminCoreBaseUrl == null || adminCoreBaseUrl.isBlank()) {
            return Optional.empty();
        }
        try {
            String route = "/admin-core-service/internal/media-file-owner/v1/course-member?fileId="
                    + URLEncoder.encode(fileId, StandardCharsets.UTF_8)
                    + "&userId=" + URLEncoder.encode(userId, StandardCharsets.UTF_8);
            ResponseEntity<String> response = internalClientUtils.makeHmacRequestWithEncodedRoute(
                    clientName, HttpMethod.GET.name(), adminCoreBaseUrl, route, null);
            String body = response == null ? null : response.getBody();
            return "true".equals(body) || "false".equals(body)
                    ? Optional.of(Boolean.valueOf(body)) : Optional.empty();
        } catch (Exception e) {
            log.warn("Could not look up who takes the course of file {}: {}", safe(fileId), e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static String safe(String s) {
        if (s == null || s.isBlank()) {
            return "-";
        }
        return s.matches("[A-Za-z0-9_-]{1,64}") ? s : "other";
    }
}
