package vacademy.io.admin_core_service.features.invoice.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.catalog_api.rules.CourseFormats;
import vacademy.io.admin_core_service.features.course_catalogue.dtos.CourseCatalogueResponse;
import vacademy.io.admin_core_service.features.course_catalogue.service.CourseCatalogueService;
import vacademy.io.admin_core_service.features.enroll_invite.repository.PackageSessionLearnerInvitationToPaymentOptionRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The format of the course a payment bought ("E-books", "Live sessions"), for the invoice's
 * Description column and {@code {{course_format}}}.
 *
 * <p>Formats are not stored on the course. A site authors them once in
 * {@code globalSettings.courseFormats} and a course belongs to one through its tags or its level
 * name ({@link CourseFormats}), which is exactly how the storefront filters by format. The invoice
 * reuses that, so an institute has no second list to keep in step.
 *
 * <p><b>Off unless asked for.</b> An institute opts in by setting
 * {@code INVOICE_SETTING.courseFormatSiteTag} to the tag of the site that defines its formats
 * (e.g. {@code "store"}). Without it nothing here runs: no lookup, no query, and every invoice
 * renders exactly as before. Nothing in here ever throws; a payment that cannot be resolved just
 * has no format.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CourseFormatResolver {

    /** {@code INVOICE_SETTING} key naming the site whose {@code courseFormats} apply. */
    public static final String SETTING_KEY = "courseFormatSiteTag";

    /** A site's formats are re-read at most this often; a bulk export renders hundreds of invoices. */
    private static final long CACHE_MILLIS = 60_000L;

    private final InstituteSettingService instituteSettingService;
    private final CourseCatalogueService courseCatalogueService;
    private final PackageSessionLearnerInvitationToPaymentOptionRepository packageSessionInvitationRepository;
    private final ObjectMapper objectMapper;

    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(CourseFormats.Resolved formats, long loadedAt) {
    }

    /** One course a payment covers: its comma-separated tags and the level it was bought at. */
    public record CourseSource(String commaTags, String levelName) {
    }

    /**
     * The site tag this institute resolves formats from; null when it has not opted in.
     */
    public String siteTagOf(Institute institute) {
        if (institute == null) {
            return null;
        }
        try {
            Object data = instituteSettingService.getSettingData(institute, "INVOICE_SETTING");
            if (data instanceof Map<?, ?> settings && settings.get(SETTING_KEY) instanceof String tag
                    && StringUtils.hasText(tag)) {
                return tag.trim();
            }
        } catch (Exception e) {
            log.warn("Could not read the course-format setting for institute {}: {}", institute.getId(),
                    e.getMessage());
        }
        return null;
    }

    /**
     * "E-books", "E-books, Live sessions" or "" for the course this payment bought. Blank when the
     * site defines no formats, the course matches none, or anything cannot be read.
     */
    public String labelFor(Institute institute, String siteTag, PaymentLog paymentLog) {
        if (institute == null || !StringUtils.hasText(siteTag)) {
            return "";
        }
        String enrollInviteId;
        try {
            if (paymentLog == null || paymentLog.getUserPlan() == null
                    || paymentLog.getUserPlan().getEnrollInvite() == null) {
                return "";
            }
            enrollInviteId = paymentLog.getUserPlan().getEnrollInvite().getId();
        } catch (Exception e) {
            log.warn("Could not resolve the course format for payment log {}: {}",
                    paymentLog != null ? paymentLog.getId() : null, e.getMessage());
            return "";
        }
        return labelForEnrollInvite(institute, siteTag, enrollInviteId);
    }

    /**
     * The same label for the courses an enroll invite sells, for callers that hold the invite id
     * rather than the payment (the payments report). Blank in the same cases; never throws.
     */
    public String labelForEnrollInvite(Institute institute, String siteTag, String enrollInviteId) {
        try {
            if (institute == null || !StringUtils.hasText(siteTag) || !StringUtils.hasText(enrollInviteId)) {
                return "";
            }
            CourseFormats.Resolved formats = formatsOf(institute.getId(), siteTag);
            if (formats == null) {
                return "";
            }
            List<CourseSource> sources = new ArrayList<>();
            var rows = packageSessionInvitationRepository.findByEnrollInviteIdAndStatusWithPackageSession(
                    enrollInviteId, List.of("ACTIVE"));
            for (var row : rows) {
                var packageSession = row.getPackageSession();
                if (packageSession == null) {
                    continue;
                }
                String tags = packageSession.getPackageEntity() == null ? null
                        : packageSession.getPackageEntity().getTags();
                String level = packageSession.getLevel() == null ? null : packageSession.getLevel().getLevelName();
                sources.add(new CourseSource(tags, level));
            }
            return String.join(", ", labels(formats, sources));
        } catch (Exception e) {
            log.warn("Could not resolve the course format for enroll invite {}: {}", enrollInviteId,
                    e.getMessage());
            return "";
        }
    }

    /**
     * The labels of every format the courses belong to, in the order they are first matched,
     * repeats dropped. Pure, so the matching rules are testable without a database.
     */
    public static List<String> labels(CourseFormats.Resolved formats, Collection<CourseSource> sources) {
        if (formats == null || sources == null) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (CourseSource source : sources) {
            for (String key : CourseFormats.courseFormatKeys(source.commaTags(), source.levelName(), formats)) {
                String label = formats.labelOf(key);
                if (StringUtils.hasText(label)) {
                    out.add(label.trim());
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** The site's authored formats, or null when it has none (or cannot be read). */
    private CourseFormats.Resolved formatsOf(String instituteId, String siteTag) {
        String key = instituteId + "|" + siteTag;
        long now = System.currentTimeMillis();
        Cached hit = cache.get(key);
        if (hit != null && now - hit.loadedAt() < CACHE_MILLIS) {
            return hit.formats();
        }
        CourseFormats.Resolved formats = null;
        try {
            CourseCatalogueResponse site = courseCatalogueService.getCatalogueByInstituteAndTag(instituteId, siteTag);
            if (site != null && StringUtils.hasText(site.getCatalogueJson())) {
                JsonNode root = objectMapper.readTree(site.getCatalogueJson());
                formats = CourseFormats.resolve(root.path("globalSettings"));
            }
        } catch (Exception e) {
            log.warn("Could not read the course formats of site '{}' for institute {}: {}", siteTag, instituteId,
                    e.getMessage());
        }
        cache.put(key, new Cached(formats, now));
        return formats;
    }
}
