package vacademy.io.admin_core_service.features.course.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterPackageSessionMapping;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterRepository;
import vacademy.io.admin_core_service.features.module.entity.ModuleChapterMapping;
import vacademy.io.admin_core_service.features.module.entity.SubjectModuleMapping;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.module.repository.ModuleRepository;
import vacademy.io.admin_core_service.features.module.repository.SubjectModuleMappingRepository;
import vacademy.io.admin_core_service.features.packages.enums.PackageSessionStatusEnum;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.subject.entity.SubjectPackageSession;
import vacademy.io.admin_core_service.features.subject.repository.SubjectPackageSessionRepository;
import vacademy.io.admin_core_service.features.subject.repository.SubjectRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.PackageEntity;
import vacademy.io.common.institute.entity.module.Module;
import vacademy.io.common.institute.entity.session.PackageSession;
import vacademy.io.common.institute.entity.student.Subject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Gives every batch (package_session) its OWN empty "DEFAULT" structure for the course depth.
 *
 * <p>Courses hide the levels above their depth behind a placeholder named DEFAULT: depth 4 has a
 * DEFAULT subject, depth 3 a DEFAULT subject + module, depth 2 a DEFAULT subject + module +
 * chapter (slides hang off that chapter). Course creation used to make ONE such chain and link it
 * to every batch, so a module (depth 4) or slide (depth 2) added in one batch showed in all of
 * them: modules belong to the subject and slides to the chapter, neither has a batch column. This
 * service makes one chain per batch instead.
 *
 * <p>Idempotent: a batch that already has a non-deleted subject is left alone (it has a
 * structure, own or shared). Depth 5 shows subjects, which the admin creates, so nothing is
 * seeded. INVITED / DELETED batches are skipped (INVITED is the landing batch for expired
 * learners and carries no content).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BatchStructureSeedService {

    static final String DEFAULT_NAME = "DEFAULT";

    private final PackageSessionRepository packageSessionRepository;
    private final SubjectRepository subjectRepository;
    private final SubjectPackageSessionRepository subjectPackageSessionRepository;
    private final ModuleRepository moduleRepository;
    private final SubjectModuleMappingRepository subjectModuleMappingRepository;
    private final ChapterRepository chapterRepository;
    private final ModuleChapterMappingRepository moduleChapterMappingRepository;
    private final ChapterPackageSessionMappingRepository chapterPackageSessionMappingRepository;

    /** Result of one seed call: which batches got a new chain and which were left as they were. */
    public record SeedResult(List<String> seeded, List<String> skipped) {
    }

    /**
     * Seed every listed batch that has no structure yet. Batches must belong to
     * {@code instituteId} (checked; a foreign id fails the whole call before anything is written).
     */
    @Transactional
    public SeedResult seed(String instituteId, List<String> packageSessionIds, String userId) {
        if (packageSessionIds == null || packageSessionIds.isEmpty()) {
            throw new VacademyException("package_session_ids is required");
        }
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(packageSessionIds));
        ids.removeIf(id -> id == null || id.isBlank());
        for (String id : ids) {
            String owner = packageSessionRepository.findInstituteIdByPackageSessionId(id).orElse(null);
            if (owner == null || !owner.equals(instituteId)) {
                throw new VacademyException("Batch " + id + " does not belong to this institute");
            }
        }
        List<String> seeded = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (String id : ids) {
            PackageSession ps = packageSessionRepository.findById(id)
                    .orElseThrow(() -> new VacademyException("Batch not found: " + id));
            if (seedOne(ps, userId)) {
                seeded.add(id);
            } else {
                skipped.add(id);
            }
        }
        return new SeedResult(seeded, skipped);
    }

    /** True when a chain was created for {@code ps}. */
    boolean seedOne(PackageSession ps, String userId) {
        String status = ps.getStatus();
        if (PackageSessionStatusEnum.INVITED.name().equalsIgnoreCase(status)
                || PackageSessionStatusEnum.DELETED.name().equalsIgnoreCase(status)) {
            return false;
        }
        Integer depth = depthOf(ps);
        if (depth == null || depth >= 5) {
            return false;
        }
        if (!subjectPackageSessionRepository.findDistinctSubjectsByPackageSessionId(ps.getId()).isEmpty()) {
            return false;
        }
        createChain(ps, depth, userId);
        return true;
    }

    /**
     * This batch's own subject: its first non-deleted subject, or a new DEFAULT one linked to this
     * batch only (with the module / chapter the depth needs). Used instead of the platform-wide
     * subject row whose id is literally "DEFAULT", which every institute would otherwise share.
     */
    @Transactional
    public Subject resolveOrCreateBatchSubject(String packageSessionId, String userId) {
        PackageSession ps = packageSessionRepository.findById(packageSessionId)
                .orElseThrow(() -> new VacademyException("Batch not found: " + packageSessionId));
        List<Subject> existing = subjectPackageSessionRepository.findDistinctSubjectsByPackageSessionId(ps.getId());
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        // The caller is adding a module under this subject, so a bare subject is enough.
        return createChain(ps, 4, userId);
    }

    private Subject createChain(PackageSession ps, int depth, String userId) {
        Subject subject = new Subject();
        subject.setSubjectName(DEFAULT_NAME);
        subject.setSubjectCode(DEFAULT_NAME);
        subject.setCredit(0);
        subject.setStatus("ACTIVE");
        subject.setCreatedByUserId(userId);
        subject = subjectRepository.save(subject);
        subjectPackageSessionRepository.save(new SubjectPackageSession(subject, ps, 1));

        if (depth <= 3) {
            Module module = new Module();
            module.setModuleName(DEFAULT_NAME);
            module.setStatus("ACTIVE");
            module.setCreatedByUserId(userId);
            module = moduleRepository.save(module);
            subjectModuleMappingRepository.save(new SubjectModuleMapping(subject, module, 1));

            if (depth <= 2) {
                Chapter chapter = new Chapter();
                chapter.setChapterName(DEFAULT_NAME);
                chapter.setStatus("ACTIVE");
                chapter.setCreatedByUserId(userId);
                chapter = chapterRepository.save(chapter);
                moduleChapterMappingRepository.save(new ModuleChapterMapping(chapter, module));
                chapterPackageSessionMappingRepository.save(new ChapterPackageSessionMapping(chapter, ps, 1));
            }
        }
        log.info("Seeded own DEFAULT structure (depth {}) for batch {}", depth, ps.getId());
        return subject;
    }

    private Integer depthOf(PackageSession ps) {
        PackageEntity pkg = ps.getPackageEntity();
        return pkg == null ? null : pkg.getCourseDepth();
    }

    public static boolean isGlobalDefaultSubjectId(String subjectId) {
        return Objects.equals(DEFAULT_NAME, subjectId);
    }
}
