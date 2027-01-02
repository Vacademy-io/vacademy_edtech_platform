package vacademy.io.admin_core_service.features.course.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterRepository;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.BatchPlan;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.ChapterAction;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.ChapterActionKind;
import vacademy.io.admin_core_service.features.module.entity.ModuleChapterMapping;
import vacademy.io.admin_core_service.features.module.entity.SubjectModuleMapping;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.module.repository.ModuleRepository;
import vacademy.io.admin_core_service.features.module.repository.SubjectModuleMappingRepository;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.admin_core_service.features.subject.repository.SubjectRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.module.Module;
import vacademy.io.common.institute.entity.student.Subject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Copy-on-write execution: copies are made, only THIS batch is relinked, progress follows. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BatchContentSplitServiceTest {

    @Mock private NamedParameterJdbcTemplate jdbc;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private SubjectRepository subjectRepository;
    @Mock private ModuleRepository moduleRepository;
    @Mock private ChapterRepository chapterRepository;
    @Mock private SubjectModuleMappingRepository subjectModuleMappingRepository;
    @Mock private ModuleChapterMappingRepository moduleChapterMappingRepository;
    @Mock private SlideRepository slideRepository;
    @Mock private CourseContentCopyService copyService;

    private BatchContentSplitService service;

    @BeforeEach
    void setUp() {
        service = new BatchContentSplitService(jdbc, transactionManager, subjectRepository, moduleRepository,
                chapterRepository, subjectModuleMappingRepository, moduleChapterMappingRepository, slideRepository,
                copyService);

        Subject s = new Subject();
        s.setId("S");
        when(subjectRepository.findById("S")).thenReturn(Optional.of(s));
        when(copyService.cloneSubjectEntity(any(), any())).thenReturn(new Subject());
        when(subjectRepository.saveAndFlush(any(Subject.class))).thenAnswer(i -> {
            Subject c = i.getArgument(0);
            c.setId("S_b");
            return c;
        });
        Subject ref = new Subject();
        ref.setId("S_b");
        when(subjectRepository.getReferenceById("S_b")).thenReturn(ref);

        Module m = new Module();
        m.setId("M");
        when(moduleRepository.findById("M")).thenReturn(Optional.of(m));
        when(copyService.cloneModuleEntity(any(), any())).thenReturn(new Module());
        when(moduleRepository.saveAndFlush(any(Module.class))).thenAnswer(i -> {
            Module c = i.getArgument(0);
            c.setId("M_b");
            return c;
        });
        Module mref = new Module();
        mref.setId("M_b");
        when(moduleRepository.getReferenceById("M_b")).thenReturn(mref);

        Chapter c = new Chapter();
        c.setId("C");
        when(chapterRepository.findById("C")).thenReturn(Optional.of(c));
        when(copyService.cloneChapterEntity(any(), any())).thenReturn(new Chapter());
        when(chapterRepository.saveAndFlush(any(Chapter.class))).thenAnswer(i -> {
            Chapter x = i.getArgument(0);
            x.setId("C_b");
            return x;
        });
        doAnswer(i -> {
            Map<String, String> slideMap = i.getArgument(3);
            slideMap.put("slide1", "slide1_b");
            return null;
        }).when(copyService).cloneSlidesOfChapter(any(), any(), any(), anyMap(), any());
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of("learner-1"));
    }

    private static BatchPlan plan(boolean withSubject) {
        LinkedHashMap<String, String> modules = new LinkedHashMap<>();
        if (withSubject) {
            modules.put("M", "S");
        }
        return new BatchPlan("b", withSubject ? List.of("S") : List.of(), modules,
                List.of(new ChapterAction("C", "M", ChapterActionKind.CLONE)));
    }

    @Test
    void chapterCopy_relinksOnlyThisBatch_andCopiesSlidesAndProgress() {
        var result = service.execute(plan(false), "admin");

        assertEquals(Map.of("C", "C_b"), result.chapterIds());
        assertEquals(Map.of("slide1", "slide1_b"), result.slideIds());
        assertEquals(1, result.learnersWithProgressCopied());

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc, atLeastOnce()).update(sql.capture(), params.capture());
        int i = sql.getAllValues().indexOf(sql.getAllValues().stream()
                .filter(s -> s.startsWith("UPDATE chapter_package_session_mapping")).findFirst().orElseThrow());
        MapSqlParameterSource p = (MapSqlParameterSource) params.getAllValues().get(i);
        assertEquals("b", p.getValue("ps"), "only this batch's link moves to the copy");
        assertEquals("C", p.getValue("old"));
        assertEquals("C_b", p.getValue("new"));

        // the copy sits under the same module (subject not copied in chapter mode)
        ArgumentCaptor<ModuleChapterMapping> mcm = ArgumentCaptor.forClass(ModuleChapterMapping.class);
        verify(moduleChapterMappingRepository).save(mcm.capture());
        verify(moduleRepository).getReferenceById("M");
        verify(subjectRepository, never()).saveAndFlush(any());
    }

    @Test
    void batchCopy_newSubjectAndModule_teacherAssignmentsFollow_chapterUnderCopiedModule() {
        var result = service.execute(plan(true), "admin");

        assertEquals(1, result.subjectsCopied());
        assertEquals(1, result.modulesCopied());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).update(sql.capture(), any(SqlParameterSource.class));
        assertTrue(sql.getAllValues().stream().anyMatch(s -> s.startsWith("UPDATE subject_session")));
        assertTrue(sql.getAllValues().stream()
                .anyMatch(s -> s.startsWith("UPDATE faculty_subject_package_session_mapping")));
        verify(subjectModuleMappingRepository).save(any(SubjectModuleMapping.class));
        verify(moduleRepository).getReferenceById("M_b");
    }

    @Test
    void chapterNoLongerInBatch_failsSoTheTransactionRollsBack() {
        when(jdbc.update(startsWith("UPDATE chapter_package_session_mapping"), any(SqlParameterSource.class)))
                .thenReturn(0);
        assertThrows(VacademyException.class, () -> service.execute(plan(false), "admin"));
    }
}
