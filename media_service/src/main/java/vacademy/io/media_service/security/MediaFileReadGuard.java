package vacademy.io.media_service.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * Whether a caller may receive a signed link for a file id, or have a private file copied to
 * the public bucket by asking for its permanent link.
 *
 * <p>Allowed: a signed internal client, a platform super admin, a file from a source listed as
 * public, a file that is already in the public bucket, and whatever {@link PrivateMediaAccessPolicy}
 * allows (a role in the institute the key carries, or a {@code private_media_access} row), or a
 * role in the institute whose id is the file's folder.
 * Otherwise the reason is:
 * <ul>
 *   <li>{@code anonymous}: no valid sign-in;</li>
 *   <li>{@code other_institute}: the key, or the file's access rows, belong to institutes the
 *       caller holds no (staff) role in;</li>
 *   <li>{@code server_only}: the source is only read by our own services (call and class
 *       recordings), so no app asks for it by id;</li>
 *   <li>{@code unknown_owner}: a signed-in caller and a file that records no institute (older
 *       uploads). Refused only when {@code security.media.file-read.unknown-owner=refuse}.</li>
 * </ul>
 *
 * <p>{@code security.media.file-read.mode}: {@code off} skips the check, {@code log}
 * writes {@code MEDIA_FILE_READ_WOULD_REFUSE} and allows, {@code enforce} (default) refuses
 * ({@code MEDIA_FILE_READ_REFUSED}).
 */
@Slf4j
@Component
public class MediaFileReadGuard {

    enum Mode { OFF, LOG, ENFORCE }

    /** Sources whose folder is always the institute id, so another institute's folder is a definite no. */
    private static final Set<String> INSTITUTE_FOLDER_SOURCES = Set.of("CALL_RECORDING", "COURSE_BUILDER",
            "PPT_PRESENTATIONS", "PPT_TO_PDF", "QUESTIONS", "SYSTEM_FILES", "WHATSAPP_INBOX",
            "WHATSAPP_TEMPLATE_MEDIA");

    private final Mode mode;
    private final boolean refuseUnknownOwner;
    private final Set<String> publicSources;
    private final Set<String> serverOnlySources;
    private final PrivateMediaAccessRepository accessRepository;

    @Autowired(required = false)
    private ClientAuthenticationService clientAuthenticationService;

    @Autowired
    public MediaFileReadGuard(@Value("${security.media.file-read.mode:enforce}") String mode,
                              @Value("${security.media.file-read.unknown-owner:allow}") String unknownOwner,
                              @Value("${security.media.file-read.public-sources:}") String publicSources,
                              @Value("${security.media.file-read.server-only-sources:}") String serverOnlySources,
                              PrivateMediaAccessRepository accessRepository) {
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = "off".equals(m) ? Mode.OFF : "enforce".equals(m) ? Mode.ENFORCE : Mode.LOG;
        this.refuseUnknownOwner = unknownOwner != null && "refuse".equalsIgnoreCase(unknownOwner.trim());
        this.publicSources = tokens(publicSources);
        this.serverOnlySources = tokens(serverOnlySources);
        this.accessRepository = accessRepository;
    }

    /**
     * @param alreadyPublic asked last, only for a file that would otherwise be refused
     * @return false only when the request must be refused
     */
    public boolean allow(String route, FileMetadata file, HttpServletRequest request, BooleanSupplier alreadyPublic) {
        if (mode == Mode.OFF || file == null || isInternalClient(request)) {
            return true;
        }
        String reason = refusal(file, callerOf(request));
        if (reason == null || alreadyPublic.getAsBoolean()) {
            return true;
        }
        boolean refuse = mode == Mode.ENFORCE && (refuseUnknownOwner || !"unknown_owner".equals(reason));
        log.warn("{} route={} reason={} source={} folder={} file={} user={}",
                refuse ? "MEDIA_FILE_READ_REFUSED" : "MEDIA_FILE_READ_WOULD_REFUSE", route, reason,
                safe(file.getSource()), safe(file.getSourceId()), safe(file.getId()), safe(userIdOf(request)));
        return !refuse;
    }

    /**
     * For a signed-in caller asking for the permanent link of a file that is only in the private
     * bucket. Anonymous callers are left to {@link MediaPublicCopyGuard}.
     */
    public java.util.function.Predicate<FileMetadata> mayPublish(String route, HttpServletRequest request) {
        return file -> userIdOf(request) == null || allow(route, file, request, () -> false);
    }

    /** The institutes the signed-in caller holds a role in. */
    public Set<String> institutesOf(HttpServletRequest request) {
        PrivateMediaAccessPolicy.Caller caller = callerOf(request);
        return caller == null ? Set.of() : caller.rolesByInstitute().keySet();
    }

    /** Null when the caller may read the file, else the reason. */
    String refusal(FileMetadata file, PrivateMediaAccessPolicy.Caller caller) {
        if (listed(publicSources, file)) {
            return null;
        }
        String key = file.getKey() == null ? "" : file.getKey().trim();
        boolean signedIn = caller != null && caller.userId() != null && !caller.userId().isBlank();
        if (!signedIn) {
            return "anonymous";
        }
        boolean institutesInKey = PrivateMediaKey.instituteOf(key) != null;
        List<PrivateMediaAccess> grants = institutesInKey || caller.superAdmin()
                ? List.of() : accessRepository.findByObjectKeyIn(List.of(key));
        if (PrivateMediaAccessPolicy.decide(key, caller, grants).allowed()) {
            return null;
        }
        String folderInstitute = folderInstitute(file);
        if (folderInstitute != null && caller.rolesByInstitute().containsKey(folderInstitute)) {
            return null;
        }
        if (listed(serverOnlySources, file)) {
            return "server_only";
        }
        boolean ownerKnown = institutesInKey
                || (folderInstitute != null && INSTITUTE_FOLDER_SOURCES.contains(
                        file.getSource().trim().toUpperCase(Locale.ROOT)))
                || grants.stream().anyMatch(g -> g.getInstituteId() != null && !g.getInstituteId().isBlank());
        return ownerKnown ? "other_institute" : "unknown_owner";
    }

    /** The folder part of {@code <SOURCE>/<uuid>/...}; for many sources it is the institute id. */
    private static String folderInstitute(FileMetadata file) {
        return PrivateMediaKey.instituteOf(file.getSourceId() + "/x/x");
    }

    static PrivateMediaAccessPolicy.Caller callerOf(HttpServletRequest request) {
        String userId = userIdOf(request);
        if (userId == null) {
            return null;
        }
        Object tokenUserId = request.getAttribute(SuperAdminAuthUtil.JWT_USER_ID_ATTRIBUTE);
        boolean superAdmin = (tokenUserId == null || tokenUserId.equals(userId))
                && SuperAdminAuthUtil.isSuperAdminUserId(userId);
        return new PrivateMediaAccessPolicy.Caller(userId, superAdmin,
                TokenInstituteRoles.fromAuthorizationHeader(request.getHeader("Authorization"), userId));
    }

    /** The signed-in user, or null. */
    private static String userIdOf(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken
                || !(auth.getPrincipal() instanceof CustomUserDetails user)) {
            return null;
        }
        return user.getUserId();
    }

    /** True for a request signed by one of our own services. */
    public boolean isInternalClientRequest(HttpServletRequest request) {
        return isInternalClient(request);
    }

    private boolean isInternalClient(HttpServletRequest request) {
        if (clientAuthenticationService == null) {
            return false;
        }
        try {
            return clientAuthenticationService.validateClient(
                    request.getHeader("clientName"), request.getHeader("Signature"));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean listed(Set<String> set, FileMetadata file) {
        return file.getSource() != null && set.contains(file.getSource().trim().toUpperCase(Locale.ROOT));
    }

    private static Set<String> tokens(String raw) {
        return Arrays.stream((raw == null ? "" : raw).split(","))
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    private static String safe(String s) {
        if (s == null || s.isBlank()) {
            return "-";
        }
        return s.matches("[A-Za-z0-9_-]{1,64}") ? s : "other";
    }
}
