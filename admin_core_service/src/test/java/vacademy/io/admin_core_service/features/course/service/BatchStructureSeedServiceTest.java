package vacademy.io.admin_core_service.features.course.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterPackageSessionMapping;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterRepository;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.module.repository.ModuleRepository;
import vacademy.io.admin_core_service.features.module.repository.SubjectModuleMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.subject.entity.SubjectPackageSession;
import vacademy.io.admin_core_service.features.subject.repository.SubjectPackageSessionRepository;
import vacademy.io.admin_core_service.features.subject.repository.SubjectRepository;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.PackageEntity;
import vacademy.io.common.institute.entity.module.Module;
import vacademy.io.common.institute.entity.session.PackageSession;
import vacademy.io.common.institute.entity.student.Subject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Each batch gets its own DEFAULT chain, never one chain linked to every batch. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BatchStructureSeedServiceTest {

    @Mock private PackageSessionRepository packageSessionRepository;
    @Mock private SubjectRepository subjectRepository;
    @Mock private SubjectPackageSessionRepository subjectPackageSessionRepository;
    @Mock private ModuleRepository moduleRepository;
    @Mock private SubjectModuleMappingRepository subjectModuleMappingRepository;
    @Mock private ChapterRepository chapterRepository;
    @Mock private ModuleChapterMappingRepository moduleChapterMappingRepository;
    @Mock private ChapterPackageSessionMappingRepository chapterPackageSessionMappingRepository;

    @InjectMocks private BatchStructureSeedService service;

    private final Map<String, PackageSession> batches = new HashMap<>();

    @BeforeEach
    void setUp() {
        when(subjectRepository.save(any(Subject.class))).thenAnswer(i -> withId((Subject) i.getArgument(0)));
        when(moduleRepository.save(any(Module.class))).thenAnswer(i -> {
            Module m = i.getArgument(0);
            m.setId(UUID.randomUUID().toString());
            return m;
        });
        when(chapterRepository.save(any(Chapter.class))).thenAnswer(i -> {
            Chapter c = i.getArgument(0);
            c.setId(UUID.randomUUID().toString());
            return c;
        });
        when(packageSessionRepository.findById(anyString()))
                .thenAnswer(i -> Optional.ofNullable(batches.get((String) i.getArgument(0))));
        when(packageSessionRepository.findInstituteIdByPackageSessionId(anyString())).thenReturn(Optional.of("inst"));
        when(subjectPackageSessionRepository.findDistinctSubjectsByPackageSessionId(anyString())).thenReturn(List.of());
    }

    private static Subject withId(Subject s) {
        s.setId(UUID.randomUUID().toString());
        return s;
    }

    private void batch(String id, int depth, String status) {
        PackageEntity pkg = new PackageEntity();
        pkg.setId("course");
        pkg.setCourseDepth(depth);
        PackageSession ps = new PackageSession();
        ps.setId(id);
        ps.setStatus(status);
        ps.setPackageEntity(pkg);
        batches.put(id, ps);
    }

    @Test
    void depthTwo_eachBatchGetsItsOwnSubjectModuleAndChapter() {
        batch("a", 2, "ACTIVE");
        batch("b", 2, "ACTIVE");

        var result = service.seed("inst", List.of("a", "b"), "u");

        assertEquals(List.of("a", "b"), result.seeded());
        ArgumentCaptor<SubjectPackageSession> links = ArgumentCaptor.forClass(SubjectPackageSession.class);
        verify(subjectPackageSessionRepository, times(2)).save(links.capture());
        Subject first = links.getAllValues().get(0).getSubject();
        Subject second = links.getAllValues().get(1).getSubject();
        assertNotEquals(first.getId(), second.getId(), "one subject per batch, not one shared subject");
        verify(moduleRepository, times(2)).save(any(Module.class));
        ArgumentCaptor<ChapterPackageSessionMapping> chapterLinks =
                ArgumentCaptor.forClass(ChapterPackageSessionMapping.class);
        verify(chapterPackageSessionMappingRepository, times(2)).save(chapterLinks.capture());
        assertEquals("a", chapterLinks.getAllValues().get(0).getPackageSession().getId());
        assertEquals("b", chapterLinks.getAllValues().get(1).getPackageSession().getId());
        assertNotEquals(chapterLinks.getAllValues().get(0).getChapter().getId(),
                chapterLinks.getAllValues().get(1).getChapter().getId());
    }

    @Test
    void depthFour_subjectOnly_depthThree_subjectAndModule() {
        batch("four", 4, "ACTIVE");
        batch("three", 3, "ACTIVE");

        service.seed("inst", List.of("four", "three"), "u");

        verify(subjectRepository, times(2)).save(any(Subject.class));
        verify(moduleRepository, times(1)).save(any(Module.class));
        verify(chapterRepository, never()).save(any(Chapter.class));
    }

    @Test
    void skipsDepthFiveInvitedAndBatchesThatAlreadyHaveASubject() {
        batch("five", 5, "ACTIVE");
        batch("invited", 3, "INVITED");
        batch("has", 3, "ACTIVE");
        when(subjectPackageSessionRepository.findDistinctSubjectsByPackageSessionId("has"))
                .thenReturn(List.of(new Subject()));

        var result = service.seed("inst", List.of("five", "invited", "has"), "u");

        assertTrue(result.seeded().isEmpty());
        assertEquals(3, result.skipped().size());
        verify(subjectRepository, never()).save(any(Subject.class));
    }

    @Test
    void refusesABatchOfAnotherInstituteBeforeWritingAnything() {
        batch("mine", 3, "ACTIVE");
        batch("theirs", 3, "ACTIVE");
        when(packageSessionRepository.findInstituteIdByPackageSessionId("theirs")).thenReturn(Optional.of("other"));

        assertThrows(VacademyException.class, () -> service.seed("inst", List.of("mine", "theirs"), "u"));
        verify(subjectRepository, never()).save(any(Subject.class));
    }

    @Test
    void resolveOrCreateBatchSubject_reusesTheBatchesOwnSubject_elseCreatesOne() {
        batch("a", 4, "ACTIVE");
        Subject own = new Subject();
        own.setId("own");
        when(subjectPackageSessionRepository.findDistinctSubjectsByPackageSessionId("a")).thenReturn(List.of(own));
        assertEquals("own", service.resolveOrCreateBatchSubject("a", "u").getId());

        batch("b", 4, "ACTIVE");
        Subject created = service.resolveOrCreateBatchSubject("b", "u");
        assertNotEquals(BatchStructureSeedService.DEFAULT_NAME, created.getId(),
                "never the platform-wide subject row whose id is DEFAULT");
        verify(subjectPackageSessionRepository).save(any(SubjectPackageSession.class));
    }
}
